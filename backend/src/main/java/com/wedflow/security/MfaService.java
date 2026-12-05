package com.wedflow.security;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
@Service
public class MfaService {
  public record Enrollment(String secret,String otpauthUri) {}
  private static final char[] BASE32="ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();
  private final JdbcTemplate db;
  private final String encryptionKey;
  private final SecureRandom random=new SecureRandom();
  public MfaService(JdbcTemplate db,@Value("${WEDFLOW_MFA_ENCRYPTION_KEY:}") String encryptionKey){this.db=db;this.encryptionKey=encryptionKey;}
  public boolean isEnabled(UUID userId) {
    return db.query("SELECT enabled_at IS NOT NULL FROM user_mfa WHERE user_id=?",(rs,n)->rs.getBoolean(1),userId).stream().findFirst().orElse(false);
  }
  @Transactional public Enrollment beginEnrollment(UUID userId) {
    String[] account=db.queryForObject("SELECT email,role FROM app_users WHERE id=?",(rs,n)->new String[]{rs.getString(1),rs.getString(2)},userId);
    if(!"ADMIN".equals(account[1])&&!"SUPER_ADMIN".equals(account[1]))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"MFA enrollment is restricted to administrators.");
    if(isEnabled(userId))throw new ResponseStatusException(HttpStatus.CONFLICT,"MFA is already enabled.");
    byte[] bytes=new byte[20];random.nextBytes(bytes);String secret=base32Encode(bytes);
    db.update("""
        INSERT INTO user_mfa(user_id,pending_secret_ciphertext,pending_expires_at,updated_at)
        VALUES(?,?,CURRENT_TIMESTAMP+INTERVAL '15 minutes',CURRENT_TIMESTAMP)
        ON CONFLICT(user_id) DO UPDATE SET pending_secret_ciphertext=EXCLUDED.pending_secret_ciphertext,
          pending_expires_at=EXCLUDED.pending_expires_at,updated_at=EXCLUDED.updated_at
        """,userId,encrypt(secret));
    String label=URLEncoder.encode("WedFlow:"+account[0],StandardCharsets.UTF_8);
    return new Enrollment(secret,"otpauth://totp/"+label+"?secret="+secret+"&issuer=WedFlow&algorithm=SHA1&digits=6&period=30");
  }
  @Transactional public List<String> confirmEnrollment(UUID userId,String code) {
    List<String> pending=db.query("""
        SELECT pending_secret_ciphertext FROM user_mfa WHERE user_id=?
          AND pending_secret_ciphertext IS NOT NULL AND pending_expires_at>CURRENT_TIMESTAMP FOR UPDATE
        """,(rs,n)->rs.getString(1),userId);
    if(pending.isEmpty())throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"The MFA setup has expired. Start again.");
    String secret=decrypt(pending.get(0));
    Long step=matchingTotpStep(base32Decode(secret),code,Instant.now().getEpochSecond());
    if(step==null)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"The authenticator code is invalid.");
    db.update("""
        UPDATE user_mfa SET secret_ciphertext=pending_secret_ciphertext,pending_secret_ciphertext=NULL,
          pending_expires_at=NULL,enabled_at=CURRENT_TIMESTAMP,last_totp_step=?,updated_at=CURRENT_TIMESTAMP
        WHERE user_id=?
        """,step,userId);
    db.update("DELETE FROM user_mfa_recovery_codes WHERE user_id=?",userId);
    List<String> codes=new ArrayList<>();
    for(int i=0;i<10;i++){
      byte[] raw=new byte[12];random.nextBytes(raw);String recovery=HexFormat.of().formatHex(raw);codes.add(recovery);
      db.update("INSERT INTO user_mfa_recovery_codes(id,user_id,code_hash) VALUES(?,?,?)",
          UUID.randomUUID(),userId,SecurityConfig.sha256(recovery));
    }
    db.update("DELETE FROM auth_tokens WHERE user_id=? AND token_kind='MFA_SETUP'",userId);
    return List.copyOf(codes);
  }
  @Transactional public boolean verifyAndConsume(UUID userId,String code) {
    if(code==null||!(code.matches("[0-9]{6}")||code.matches("[0-9a-f]{24}")))return false;
    List<String> encrypted=db.query("""
        SELECT secret_ciphertext FROM user_mfa WHERE user_id=? AND enabled_at IS NOT NULL AND secret_ciphertext IS NOT NULL
        """,(rs,n)->rs.getString(1),userId);
    if(encrypted.isEmpty())return false;
    Long step=matchingTotpStep(base32Decode(decrypt(encrypted.get(0))),code,Instant.now().getEpochSecond());
    if(step!=null){
      int updated=db.update("""
          UPDATE user_mfa SET last_totp_step=?,updated_at=CURRENT_TIMESTAMP
          WHERE user_id=? AND (last_totp_step IS NULL OR last_totp_step<?)
          """,step,userId,step);
      return updated==1;
    }
    List<UUID> codes=db.query("""
        SELECT id FROM user_mfa_recovery_codes WHERE user_id=? AND code_hash=? AND used_at IS NULL FOR UPDATE
        """,(rs,n)->rs.getObject(1,UUID.class),userId,SecurityConfig.sha256(code));
    if(codes.isEmpty())return false;
    db.update("UPDATE user_mfa_recovery_codes SET used_at=CURRENT_TIMESTAMP WHERE id=? AND used_at IS NULL",codes.get(0));
    return true;
  }
  private String encrypt(String plain) {
    try{
      byte[] key=Base64.getDecoder().decode(encryptionKey);if(key.length!=32)throw new IllegalStateException();
      byte[] iv=new byte[12];random.nextBytes(iv);Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));
      byte[] encrypted=cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
      ByteBuffer packed=ByteBuffer.allocate(iv.length+encrypted.length);packed.put(iv).put(encrypted);
      return Base64.getEncoder().encodeToString(packed.array());
    }catch(Exception ex){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Administrator MFA is not configured. Contact the system operator.");}
  }
  private String decrypt(String ciphertext) {
    try{
      byte[] key=Base64.getDecoder().decode(encryptionKey);if(key.length!=32)throw new IllegalStateException();
      byte[] packed=Base64.getDecoder().decode(ciphertext);if(packed.length<29)throw new IllegalStateException();
      byte[] iv=java.util.Arrays.copyOfRange(packed,0,12),encrypted=java.util.Arrays.copyOfRange(packed,12,packed.length);
      Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));
      return new String(cipher.doFinal(encrypted),StandardCharsets.UTF_8);
    }catch(Exception ex){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Administrator MFA is temporarily unavailable. Contact the system operator.");}
  }
  static boolean verifyTotp(byte[] secret,String code,long epochSeconds){return matchingTotpStep(secret,code,epochSeconds)!=null;}
  static Long matchingTotpStep(byte[] secret,String code,long epochSeconds) {
    if(secret==null||code==null||!code.matches("[0-9]{6}"))return null;
    long current=epochSeconds/30;
    for(long step=current+1;step>=current-1;step--){
      try{
        String expected=totp(secret,step);
        if(MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),code.getBytes(StandardCharsets.US_ASCII)))return step;
      }catch(Exception ignored){return null;}
    }
    return null;
  }
  static String totp(byte[] secret,long step)throws Exception {
    Mac mac=Mac.getInstance("HmacSHA1");mac.init(new SecretKeySpec(secret,"HmacSHA1"));
    byte[] digest=mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
    int offset=digest[digest.length-1]&15;
    int binary=((digest[offset]&127)<<24)|((digest[offset+1]&255)<<16)|((digest[offset+2]&255)<<8)|(digest[offset+3]&255);
    return String.format(Locale.ROOT,"%06d",binary%1_000_000);
  }
  private static String base32Encode(byte[] input) {
    StringBuilder out=new StringBuilder();int buffer=0,bits=0;
    for(byte value:input){buffer=(buffer<<8)|(value&255);bits+=8;while(bits>=5){out.append(BASE32[(buffer>>(bits-5))&31]);bits-=5;}}
    if(bits>0)out.append(BASE32[(buffer<<(5-bits))&31]);return out.toString();
  }
  private static byte[] base32Decode(String value) {
    ByteArrayOutputStream out=new ByteArrayOutputStream();int buffer=0,bits=0;
    for(char ch:value.toUpperCase(Locale.ROOT).toCharArray()){
      if(ch=='=')continue;int index=new String(BASE32).indexOf(ch);if(index<0)throw new IllegalArgumentException("Invalid Base32 secret");
      buffer=(buffer<<5)|index;bits+=5;if(bits>=8){out.write((buffer>>(bits-8))&255);bits-=8;}
    }
    return out.toByteArray();
  }
}
