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

@Service
public class MemoryCoordinator {
    private final JdbcTemplate db; private final MemoryService memory; private final CustomerIdentityResolver identities;
    private final UserRepository users; private final RefreshTokenService refreshTokens;
    public MemoryCoordinator(JdbcTemplate db,MemoryService memory,CustomerIdentityResolver identities,UserRepository users,RefreshTokenService refreshTokens){this.db=db;this.memory=memory;this.identities=identities;this.users=users;this.refreshTokens=refreshTokens;}
    public List<MemoryService.Fact> mine(Authentication a){return memory.list(requireBuyer(a));}
    public List<MemoryService.Fact> adminList(Authentication a,long buyer){requireAdmin(a);audit(actor(a),buyer,"LIST","SUCCESS");return memory.list(buyer);}
    @Transactional
    public Deletion requestMine(Authentication a,String confirmation,boolean account){long buyer=requireBuyer(a);String expected=users.findById(buyer).orElseThrow().getUsername();if(!expected.equals(confirmation))throw invalid();return isolate(actor(a),buyer,account);}
    @Transactional
    public Deletion requestAdmin(Authentication a,long buyer,String confirmation){requireAdmin(a);if(!("DELETE "+buyer).equals(confirmation))throw invalid();return isolate(actor(a),buyer,false);}
    @Transactional
    Deletion isolate(long actor,long buyer,boolean account){
        db.update("insert into bb_memory_user_control(buyer_id) values (?) on conflict (buyer_id) do nothing",buyer);
        db.queryForObject("select buyer_id from bb_memory_user_control where buyer_id=? for update",Long.class,buyer);
        db.update("update bb_memory_user_control set writes_blocked=true,generation=generation+1,delete_state='DELETE_PENDING',delete_attempt_count=0,delete_next_attempt_at=now(),account_delete_requested=?,updated_at=now() where buyer_id=?",account,buyer);
        db.update("update bb_memory_outbox set state='CANCELLED',lease_until=null where buyer_id=? and state in ('PENDING','RETRY','LEASED')",buyer);
        audit(actor,buyer,account?"ACCOUNT_DELETE_REQUEST":"DELETE_REQUEST","PENDING");return new Deletion("PENDING");
    }
    @Transactional
    void finishDelete(long buyer){
        Boolean account=db.queryForObject("select account_delete_requested from bb_memory_user_control where buyer_id=? for update",Boolean.class,buyer);
        db.update("update bb_memory_user_control set delete_state='DELETED',delete_next_attempt_at=null,updated_at=now() where buyer_id=?",buyer);
        audit(buyer,buyer,"DELETE_COMPLETE","SUCCESS");
        if(Boolean.TRUE.equals(account)){users.lockById(buyer).ifPresent(u->{u.setEnabled(false);users.save(u);});refreshTokens.revokeAllForUser(buyer,Instant.now());audit(buyer,buyer,"ACCOUNT_DISABLED","SUCCESS");}
    }
    @Transactional void failDelete(long buyer){db.update("update bb_memory_user_control set delete_state='DELETE_RETRY',delete_attempt_count=delete_attempt_count+1,delete_next_attempt_at=now()+make_interval(secs => least(3600,power(2,least(delete_attempt_count,10))::int)),updated_at=now() where buyer_id=?",buyer);}
    List<Long> deletions(){return db.queryForList("select buyer_id from bb_memory_user_control where delete_state in ('DELETE_PENDING','DELETE_RETRY') and delete_next_attempt_at<=now() order by delete_next_attempt_at limit 10",Long.class);}
    private void audit(long actor,long buyer,String action,String result){db.update("insert into bb_memory_audit(actor_id,buyer_id,action,result) values (?,?,?,?)",actor,buyer,action,result);}
    private long requireBuyer(Authentication a){long id=actor(a);if(!identities.isCustomer(a))throw denied();return id;}
    private void requireAdmin(Authentication a){if(a==null||a.getAuthorities().stream().noneMatch(x->x.getAuthority().equals("ROLE_PLATFORM_ADMIN")))throw denied();}
    private long actor(Authentication a){return identities.resolveCustomerId(a).orElseThrow(()->new ApiException(ErrorCode.UNAUTHORIZED,"error.auth.invalid_credentials"));}
    private ApiException denied(){return new ApiException(ErrorCode.FORBIDDEN,"error.auth.forbidden");}private ApiException invalid(){return new ApiException(ErrorCode.INVALID_REQUEST,"error.validation");}
    public record Deletion(String state){}
}
