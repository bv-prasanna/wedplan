package com.wedflow.audit;
import com.wedflow.security.SecurityConfig;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
@Service
public class AuditEventService {
  private static final String ZERO_HASH="0".repeat(64);
  private final JdbcTemplate db;
  public AuditEventService(JdbcTemplate db){this.db=db;}
  public record Integrity(boolean valid,long verifiedEvents,long headSequence,String headHash){}
  private record Head(long sequence,String hash){}
  private record ChainRow(long sequence,String previousHash,String eventHash,String payload){}
  @Transactional public void record(UUID actor,String action,UUID subject,EventLocation location){record(actor,action,subject,location,null,null);}
  @Transactional public void record(UUID actor,String action,UUID subject,EventLocation location,Integer status,String requestId){
    EventLocation geo=location==null?EventLocation.unavailable("NOT_PROVIDED"):location;
    UUID id=UUID.randomUUID();OffsetDateTime created=OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    Head head=db.queryForObject("SELECT last_sequence,last_hash FROM audit_chain_heads WHERE id=1 FOR UPDATE",(rs,n)->new Head(rs.getLong(1),rs.getString(2)));
    long sequence=head.sequence()+1;String payload=canonical(id,actor,action,subject,created,geo,status,requestId);
    String hash=SecurityConfig.sha256(head.hash()+"\n"+payload);
    db.update("""
        INSERT INTO audit_events(id,actor_id,action,subject_id,latitude,longitude,location_source,
          location_accuracy_m,location_recorded_at,location_unavailable_reason,http_status,request_id,
          created_at,chain_sequence,previous_hash,event_hash,canonical_payload)
        VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
        """,id,actor,action,subject,geo.latitude(),geo.longitude(),geo.source(),geo.accuracyMeters(),
        geo.recordedAt(),geo.unavailableReason(),status,requestId,created,sequence,head.hash(),hash,payload);
    db.update("UPDATE audit_chain_heads SET last_sequence=?,last_hash=?,updated_at=CURRENT_TIMESTAMP WHERE id=1",sequence,hash);
  }
  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
  public Integrity verifyChain(){
    List<ChainRow> rows=db.query("""
        SELECT chain_sequence,previous_hash,event_hash,canonical_payload FROM audit_events
        WHERE chain_sequence IS NOT NULL ORDER BY chain_sequence
        """,(rs,n)->new ChainRow(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4)));
    String previous=ZERO_HASH;long expected=1,verified=0;boolean valid=true;
    for(ChainRow row:rows){
      if(row.sequence()!=expected||!previous.equals(row.previousHash())||
          !SecurityConfig.sha256(previous+"\n"+row.payload()).equals(row.eventHash())){valid=false;break;}
      previous=row.eventHash();expected++;verified++;
    }
    Head head=db.queryForObject("SELECT last_sequence,last_hash FROM audit_chain_heads WHERE id=1",(rs,n)->new Head(rs.getLong(1),rs.getString(2)));
    valid=valid&&head.sequence()==verified&&head.hash().equals(previous);
    return new Integrity(valid,verified,head.sequence(),head.hash());
  }
  private static String canonical(UUID id,UUID actor,String action,UUID subject,OffsetDateTime created,
      EventLocation geo,Integer status,String requestId){
    return String.join(".",field(id.toString()),field(actor==null?null:actor.toString()),field(action),
      field(subject==null?null:subject.toString()),field(created.toInstant().toString()),
      field(geo.latitude()==null?null:geo.latitude().toPlainString()),
      field(geo.longitude()==null?null:geo.longitude().toPlainString()),field(geo.source()),
      field(geo.accuracyMeters()==null?null:geo.accuracyMeters().toPlainString()),
      field(geo.recordedAt()==null?null:geo.recordedAt().toInstant().toString()),
      field(geo.unavailableReason()),field(status==null?null:status.toString()),field(requestId));
  }
  private static String field(String value){return value==null?"-":Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));}
}
