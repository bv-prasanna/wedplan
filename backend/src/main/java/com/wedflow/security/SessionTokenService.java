package com.wedflow.security;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
@Service
public class SessionTokenService {
  public record IssuedToken(String accessToken,long expiresInSeconds){}
  public record IssuedSession(UUID familyId,String accessToken,String refreshToken,long expiresInSeconds){}
  private record RefreshRow(UUID id,UUID userId,UUID familyId,String issuedRole,Timestamp expiresAt,Timestamp familyExpiresAt,
      Timestamp lastUsedAt,Timestamp rotatedAt,Timestamp revokedAt){}
  private record UserState(String role,Timestamp emailVerifiedAt,boolean mfaEnabled){}
  private final JdbcTemplate db;
  private final SecureRandom random=new SecureRandom();
  public SessionTokenService(JdbcTemplate db){this.db=db;}

  public IssuedToken issue(UUID userId,String tokenKind,long ttlMinutes,boolean mfaVerified){
    if(ttlMinutes<1||ttlMinutes>15||!Set.of("MFA_CHALLENGE","MFA_SETUP").contains(tokenKind))
      throw new IllegalArgumentException("Invalid session token parameters");
    Instant now=Instant.now().truncatedTo(ChronoUnit.MICROS);
    String token=randomToken();
    db.update("""
        INSERT INTO auth_tokens(id,user_id,token_hash,expires_at,token_kind,mfa_verified,mfa_verified_at,created_at,last_used_at,family_id,revoked_at)
        VALUES(?,?,?,?,?,?,?,?,?,NULL,NULL)
        """,UUID.randomUUID(),userId,SecurityConfig.sha256(token),Timestamp.from(now.plus(Duration.ofMinutes(ttlMinutes))),
        tokenKind,mfaVerified,null,Timestamp.from(now),Timestamp.from(now));
    return new IssuedToken(token,Duration.ofMinutes(ttlMinutes).toSeconds());
  }

  @Transactional
  public IssuedSession issueSession(UUID userId,long accessTtlMinutes,int refreshTtlDays,boolean mfaVerified){
    validateTtls(accessTtlMinutes,refreshTtlDays);
    Instant now=Instant.now().truncatedTo(ChronoUnit.MICROS);
    List<UserState> states=db.query("""
        SELECT u.role,u.email_verified_at,
          EXISTS(SELECT 1 FROM user_mfa m WHERE m.user_id=u.id AND m.enabled_at IS NOT NULL) AS mfa_enabled
        FROM app_users u WHERE u.id=?
        """,(rs,n)->new UserState(rs.getString("role"),rs.getTimestamp("email_verified_at"),rs.getBoolean("mfa_enabled")),userId);
    if(states.isEmpty()||states.get(0).emailVerifiedAt()==null)throw new IllegalArgumentException("Verified account is required for session issuance");
    UserState state=states.get(0);String role=state.role();
    boolean administrator="ADMIN".equals(role)||"SUPER_ADMIN".equals(role);
    if(administrator!=mfaVerified||(administrator&&!state.mfaEnabled()))
      throw new IllegalArgumentException("Privileged session issuance requires completed MFA");
    UUID family=UUID.randomUUID();
    Instant familyExpires=now.plus(Duration.ofDays(30));
    String access=createAccess(userId,family,accessTtlMinutes,mfaVerified,now);
    String refresh=createRefresh(userId,family,role,refreshTtlDays,familyExpires,now);
    return new IssuedSession(family,access,refresh,Duration.ofMinutes(accessTtlMinutes).toSeconds());
  }

  /** Returns null on invalid, expired, idle, revoked or replayed credentials.
   * Family revocation is committed before the controller converts null to 401. */
  @Transactional
  public IssuedSession rotate(String presentedRefreshToken,long accessTtlMinutes,int refreshTtlDays){
    validateTtls(accessTtlMinutes,refreshTtlDays);
    if(presentedRefreshToken==null||!presentedRefreshToken.matches("[0-9a-f]{64}"))return null;
    List<RefreshRow> rows=db.query("""
        SELECT id,user_id,family_id,issued_role,expires_at,family_expires_at,last_used_at,rotated_at,revoked_at
        FROM auth_refresh_tokens WHERE token_hash=? FOR UPDATE
        """,(rs,n)->new RefreshRow(rs.getObject("id",UUID.class),rs.getObject("user_id",UUID.class),
            rs.getObject("family_id",UUID.class),rs.getString("issued_role"),rs.getTimestamp("expires_at"),rs.getTimestamp("family_expires_at"),
            rs.getTimestamp("last_used_at"),rs.getTimestamp("rotated_at"),rs.getTimestamp("revoked_at")),
        SecurityConfig.sha256(presentedRefreshToken));
    if(rows.isEmpty())return null;
    RefreshRow row=rows.get(0);
    Instant now=Instant.now();
    if(row.rotatedAt()!=null||row.revokedAt()!=null||
        !row.expiresAt().toInstant().isAfter(now)||
        !row.familyExpiresAt().toInstant().isAfter(now)||
        !row.lastUsedAt().toInstant().isAfter(now.minus(Duration.ofMinutes(30)))){
      revokeFamily(row.familyId());
      return null;
    }
    List<UserState> users=db.query("""
        SELECT u.role,u.email_verified_at,
          EXISTS(SELECT 1 FROM user_mfa m WHERE m.user_id=u.id AND m.enabled_at IS NOT NULL) AS mfa_enabled
        FROM app_users u WHERE u.id=?
        """,(rs,n)->new UserState(rs.getString("role"),rs.getTimestamp("email_verified_at"),rs.getBoolean("mfa_enabled")),row.userId());
    if(users.isEmpty()||users.get(0).emailVerifiedAt()==null){
      revokeFamily(row.familyId());return null;
    }
    UserState user=users.get(0);
    boolean admin="ADMIN".equals(user.role())||"SUPER_ADMIN".equals(user.role());
    if(!user.role().equals(row.issuedRole())||(admin&&!user.mfaEnabled())){revokeFamily(row.familyId());return null;}
    UUID replacementId=UUID.randomUUID();
    int rotated=db.update("""
        UPDATE auth_refresh_tokens SET rotated_at=CURRENT_TIMESTAMP,last_used_at=CURRENT_TIMESTAMP,replaced_by=?
        WHERE id=? AND rotated_at IS NULL AND revoked_at IS NULL
        """,replacementId,row.id());
    if(rotated!=1){revokeFamily(row.familyId());return null;}
    db.update("UPDATE auth_tokens SET revoked_at=CURRENT_TIMESTAMP WHERE family_id=? AND token_kind='ACCESS' AND revoked_at IS NULL",row.familyId());
    String access=createAccess(row.userId(),row.familyId(),accessTtlMinutes,admin,now);
    String refresh=createRefreshWithId(replacementId,row.userId(),row.familyId(),refreshTtlDays,row.issuedRole(),row.familyExpiresAt().toInstant(),now);
    return new IssuedSession(row.familyId(),access,refresh,Duration.ofMinutes(accessTtlMinutes).toSeconds());
  }

  @Transactional
  public void revokeFamily(UUID familyId){
    if(familyId==null)return;
    db.update("UPDATE auth_refresh_tokens SET revoked_at=COALESCE(revoked_at,CURRENT_TIMESTAMP) WHERE family_id=?",familyId);
    db.update("UPDATE auth_tokens SET revoked_at=COALESCE(revoked_at,CURRENT_TIMESTAMP) WHERE family_id=?",familyId);
  }

  private String createAccess(UUID userId,UUID family,long ttl,boolean mfaVerified,Instant now){
    String token=randomToken();
    db.update("""
        INSERT INTO auth_tokens(id,user_id,token_hash,expires_at,token_kind,mfa_verified,mfa_verified_at,
          created_at,last_used_at,family_id,revoked_at)
        VALUES(?,?,?,?,'ACCESS',?,?,?,?,?,NULL)
        """,UUID.randomUUID(),userId,SecurityConfig.sha256(token),Timestamp.from(now.plus(Duration.ofMinutes(ttl))),
        mfaVerified,null,Timestamp.from(now),Timestamp.from(now),family);
    return token;
  }

  private String createRefresh(UUID userId,UUID family,String role,int ttlDays,Instant familyExpires,Instant now){
    return createRefreshWithId(UUID.randomUUID(),userId,family,ttlDays,role,familyExpires,now);
  }

  private String createRefreshWithId(UUID id,UUID userId,UUID family,int ttlDays,String role,Instant familyExpires,Instant now){
    String token=randomToken();
    Instant expiry=now.plus(Duration.ofDays(ttlDays)).isBefore(familyExpires)
        ?now.plus(Duration.ofDays(ttlDays)):familyExpires;
    db.update("""
        INSERT INTO auth_refresh_tokens(id,user_id,family_id,issued_role,token_hash,created_at,last_used_at,expires_at,family_expires_at)
        VALUES(?,?,?,?,?,?,?,?,?)
        """,id,userId,family,role,SecurityConfig.sha256(token),Timestamp.from(now),Timestamp.from(now),Timestamp.from(expiry),Timestamp.from(familyExpires));
    return token;
  }

  private String randomToken(){byte[] bytes=new byte[32];random.nextBytes(bytes);return HexFormat.of().formatHex(bytes);}
  private static void validateTtls(long accessMinutes,int refreshDays){
    if(accessMinutes<5||accessMinutes>60||refreshDays<1||refreshDays>30)
      throw new IllegalArgumentException("Access or refresh token lifetime is outside the supported range");
  }
}
