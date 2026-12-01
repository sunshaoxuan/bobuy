package com.bobbuy.memory;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.CustomerIdentityResolver;
import com.bobbuy.service.RefreshTokenService;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Value;

@Service
public class MemoryCoordinator {
    private final JdbcTemplate db; private final MemoryService memory; private final CustomerIdentityResolver identities;
    private final UserRepository users; private final RefreshTokenService refreshTokens;
    private final boolean enabled;
    public MemoryCoordinator(JdbcTemplate db,MemoryService memory,CustomerIdentityResolver identities,UserRepository users,RefreshTokenService refreshTokens,@Value("${bobbuy.mem0.enabled:false}") boolean enabled){this.db=db;this.memory=memory;this.identities=identities;this.users=users;this.refreshTokens=refreshTokens;this.enabled=enabled;}
    public List<MemoryService.Fact> mine(Authentication a){long buyer=requireBuyer(a); if(isDeleting(buyer)) return List.of(); return memory.list(buyer);}
    public List<MemoryService.Fact> adminList(Authentication a,long buyer){requireAdmin(a);audit(actor(a),buyer,"LIST","SUCCESS");return isDeleting(buyer)?List.of():memory.list(buyer);}
    @Transactional
    public Deletion requestMine(Authentication a,String confirmation,boolean account){long buyer=requireBuyer(a);String expected=users.findById(buyer).orElseThrow().getUsername();if(!expected.equals(confirmation))throw invalid();return isolate(actor(a),buyer,account);}
    @Transactional
    public Deletion requestAdmin(Authentication a,long buyer,String confirmation){requireAdmin(a);if(!("DELETE "+buyer).equals(confirmation))throw invalid();return isolate(actor(a),buyer,false);}
    @Transactional
    Deletion isolate(long actor,long buyer,boolean account){
        if(!enabled) return new Deletion("UNAVAILABLE");
        db.update("insert into bb_memory_user_control(buyer_id) values (?) on conflict (buyer_id) do nothing",buyer);
        db.queryForObject("select buyer_id from bb_memory_user_control where buyer_id=? for update",Long.class,buyer);
        db.update("update bb_memory_user_control set writes_blocked=true,generation=generation+1,delete_state='DELETE_PENDING',delete_attempt_count=0,delete_confirmation_count=0,delete_next_attempt_at=now(),account_delete_requested=(account_delete_requested or ?),updated_at=now() where buyer_id=?",account,buyer);
        db.update("update bb_memory_outbox set state='CANCELLED',lease_until=null where buyer_id=? and state in ('PENDING','RETRY')",buyer);
        audit(actor,buyer,account?"ACCOUNT_DELETE_REQUEST":"DELETE_REQUEST","PENDING");return new Deletion("PENDING");
    }
    @Transactional
    void finishDelete(long buyer){
        Boolean account=db.queryForObject("select account_delete_requested from bb_memory_user_control where buyer_id=? for update",Boolean.class,buyer);
        db.update("update bb_memory_user_control set delete_state='DELETED',writes_blocked=account_delete_requested,delete_next_attempt_at=null,updated_at=now() where buyer_id=?",buyer);
        audit(buyer,buyer,"DELETE_COMPLETE","SUCCESS");
        if(Boolean.TRUE.equals(account)){users.lockById(buyer).ifPresent(u->{u.setEnabled(false);users.save(u);});refreshTokens.revokeAllForUser(buyer,Instant.now());audit(buyer,buyer,"ACCOUNT_DISABLED","SUCCESS");}
    }
    @Transactional boolean confirmDelete(long buyer){
        Integer confirmations=db.queryForObject("select delete_confirmation_count from bb_memory_user_control where buyer_id=? for update",Integer.class,buyer);
        if(confirmations!=null && confirmations>=1){finishDelete(buyer);return true;}
        db.update("update bb_memory_user_control set delete_confirmation_count=delete_confirmation_count+1,delete_state='DELETE_RETRY',delete_next_attempt_at=now()+interval '1 second',updated_at=now() where buyer_id=?",buyer);
        return false;
    }
    @Transactional void failDelete(long buyer){db.update("update bb_memory_user_control set delete_state='DELETE_RETRY',delete_attempt_count=delete_attempt_count+1,delete_next_attempt_at=now()+make_interval(secs => least(3600,power(2,least(delete_attempt_count,10))::int)),updated_at=now() where buyer_id=?",buyer);}
    List<Long> deletions(){return db.queryForList("select u.buyer_id from bb_memory_user_control u where u.delete_state in ('DELETE_PENDING','DELETE_RETRY') and u.delete_next_attempt_at<=now() and not exists(select 1 from bb_memory_outbox o where o.buyer_id=u.buyer_id and o.state='LEASED' and o.lease_until>=now()) order by u.delete_next_attempt_at limit 10",Long.class);}
    @Transactional public Deletion status(Authentication a){long buyer=requireBuyer(a);if(!enabled)return new Deletion("UNAVAILABLE");return new Deletion(db.query("select delete_state from bb_memory_user_control where buyer_id=?",(r,n)->r.getString(1),buyer).stream().findFirst().orElse("ACTIVE"));}
    boolean isDeleting(long buyer){return !db.queryForList("select delete_state from bb_memory_user_control where buyer_id=? and delete_state in ('DELETE_PENDING','DELETE_RETRY','VERIFY_PENDING')",String.class,buyer).isEmpty();}
    private void audit(long actor,long buyer,String action,String result){db.update("insert into bb_memory_audit(actor_id,buyer_id,action,result) values (?,?,?,?)",actor,buyer,action,result);}
    private long requireBuyer(Authentication a){long id=actor(a);if(!identities.isCustomer(a))throw denied();return id;}
    private void requireAdmin(Authentication a){if(a==null||a.getAuthorities().stream().noneMatch(x->x.getAuthority().equals("ROLE_PLATFORM_ADMIN")))throw denied();}
    private long actor(Authentication a){return identities.resolveCustomerId(a).orElseThrow(()->new ApiException(ErrorCode.UNAUTHORIZED,"error.auth.invalid_credentials"));}
    private ApiException denied(){return new ApiException(ErrorCode.FORBIDDEN,"error.auth.forbidden");}private ApiException invalid(){return new ApiException(ErrorCode.INVALID_REQUEST,"error.validation");}
    public record Deletion(String state){}
}
