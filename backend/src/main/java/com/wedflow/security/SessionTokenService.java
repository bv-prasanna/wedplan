package com.wedflow.security;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
@Service
public class SessionTokenService {
  public record IssuedToken(String accessToken,long expiresInSeconds) {}
  private final JdbcTemplate db;
  private final SecureRandom random=new SecureRandom();
  public SessionTokenService(JdbcTemplate db){this.db=db;}
  public IssuedToken issue(UUID userId,String tokenKind,long ttlMinutes,boolean mfaVerified) {
    if(ttlMinutes<1||ttlMinutes>1440||!Set.of("ACCESS","MFA_CHALLENGE","MFA_SETUP").contains(tokenKind))
      throw new IllegalArgumentException("Invalid session token parameters");
    byte[] bytes=new byte[32];random.nextBytes(bytes);
    String token=HexFormat.of().formatHex(bytes);
    Instant now=Instant.now().truncatedTo(ChronoUnit.MICROS);
    Timestamp created=Timestamp.from(now),expires=Timestamp.from(now.plus(Duration.ofMinutes(ttlMinutes)));
    db.update("""
        INSERT INTO auth_tokens(id,user_id,token_hash,expires_at,token_kind,mfa_verified,mfa_verified_at,created_at,last_used_at)
        VALUES(?,?,?,?,?,?,?,?,?)
        """,UUID.randomUUID(),userId,SecurityConfig.sha256(token),expires,tokenKind,mfaVerified,
        mfaVerified?created:null,created,created);
    return new IssuedToken(token,Duration.ofMinutes(ttlMinutes).toSeconds());
  }
}
