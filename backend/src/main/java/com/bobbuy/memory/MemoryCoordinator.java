package com.bobbuy.memory;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.repository.UserRepository;
import com.bobbuy.security.CustomerIdentityResolver;
import com.bobbuy.service.RefreshTokenService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MemoryCoordinator {
    private final JdbcTemplate db;
    private final MemoryService memory;
    private final CustomerIdentityResolver identities;
    private final UserRepository users;
    private final RefreshTokenService refreshTokens;
    private final boolean enabled;

    public MemoryCoordinator(JdbcTemplate db, MemoryService memory, CustomerIdentityResolver identities,
                             UserRepository users, RefreshTokenService refreshTokens,
                             @Value("${bobbuy.mem0.enabled:false}") boolean enabled) {
        this.db = db;
        this.memory = memory;
        this.identities = identities;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.enabled = enabled;
    }

    public List<MemoryService.Fact> mine(Authentication authentication) {
        long buyer = requireBuyer(authentication);
        return isDeleting(buyer) ? List.of() : memory.list(buyer);
    }

    public List<MemoryService.Fact> adminList(Authentication authentication, long buyer) {
        requireAdmin(authentication);
        audit(actor(authentication), buyer, "LIST", "SUCCESS");
        return isDeleting(buyer) ? List.of() : memory.list(buyer);
    }

    @Transactional
    public Deletion requestMine(Authentication authentication, String confirmation, boolean account) {
        long buyer = requireBuyer(authentication);
        String expected = users.findById(buyer).orElseThrow().getUsername();
        if (!expected.equals(confirmation)) throw invalid();
        return isolate(actor(authentication), buyer, account);
    }

    @Transactional
    public Deletion requestAdmin(Authentication authentication, long buyer, String confirmation) {
        requireAdmin(authentication);
        if (!("DELETE " + buyer).equals(confirmation)) throw invalid();
        return isolate(actor(authentication), buyer, false);
    }

    @Transactional
    Deletion isolate(long actor, long buyer, boolean account) {
        if (!enabled) return new Deletion("UNAVAILABLE");
        db.update("insert into bb_memory_user_control(buyer_id) values (?) on conflict (buyer_id) do nothing", buyer);
        db.queryForObject("select buyer_id from bb_memory_user_control where buyer_id=? for update", Long.class, buyer);
        Boolean alreadyDeleting = db.queryForObject("""
            select delete_state in ('DELETE_PENDING','DELETE_RETRY','VERIFY_PENDING')
              from bb_memory_user_control where buyer_id=?
            """, Boolean.class, buyer);
        if (Boolean.TRUE.equals(alreadyDeleting)) {
            db.update("update bb_memory_user_control set account_delete_requested=(account_delete_requested or ?),updated_at=now() where buyer_id=?", account, buyer);
            audit(actor, buyer, account ? "ACCOUNT_DELETE_REQUEST" : "DELETE_REQUEST", "PENDING");
            return new Deletion("PENDING");
        }
        db.update("""
            update bb_memory_user_control
               set writes_blocked=true, generation=generation+1, delete_state='DELETE_PENDING',
                   delete_generation=generation+1,
                   delete_attempt_count=0, delete_confirmation_count=0, delete_next_attempt_at=now(),
                   delete_claim_token=null, delete_lease_until=null,
                   account_delete_requested=(account_delete_requested or ?), updated_at=now()
             where buyer_id=?
            """, account, buyer);
        db.update("""
            update bb_memory_outbox set state='CANCELLED',lease_until=null
             where buyer_id=? and state in ('PENDING','RETRY')
            """, buyer);
        audit(actor, buyer, account ? "ACCOUNT_DELETE_REQUEST" : "DELETE_REQUEST", "PENDING");
        return new Deletion("PENDING");
    }

    /** Claims one user at a time across all worker instances. */
    @Transactional
    DeleteClaim claimDeletion() {
        List<Long> buyers = db.queryForList("""
            select buyer_id from bb_memory_user_control
             where delete_state in ('DELETE_PENDING','DELETE_RETRY','VERIFY_PENDING')
               and delete_next_attempt_at<=now()
               and (delete_lease_until is null or delete_lease_until<now())
               and not exists (
                   select 1 from bb_memory_write_attempt a join bb_memory_outbox o on o.id=a.outbox_id
                    where o.buyer_id=bb_memory_user_control.buyer_id and a.outcome='UNKNOWN'
                      and o.state='LEASED' and o.lease_until>=now()
               )
             order by delete_next_attempt_at
             for update skip locked limit 1
            """, Long.class);
        if (buyers.isEmpty()) return null;
        long buyer = buyers.get(0);
        UUID token = UUID.randomUUID();
        Long generation = db.queryForObject("select delete_generation from bb_memory_user_control where buyer_id=?", Long.class, buyer);
        db.update("""
            update bb_memory_user_control
               set delete_claim_token=?,delete_lease_until=now()+interval '30 seconds'
             where buyer_id=?
            """, token, buyer);
        return new DeleteClaim(buyer, generation, token);
    }

    /**
     * Completes only a normal, fully observed path. Any historically unknown write
     * makes emptiness provisional forever; compensation continues at a bounded rate.
     */
    @Transactional
    boolean confirmDelete(DeleteClaim claim) {
        if (!ownsClaim(claim)) return false;
        boolean unknownWrite = Boolean.TRUE.equals(db.queryForObject("""
            select exists(
                select 1 from bb_memory_write_attempt a
                join bb_memory_outbox o on o.id=a.outbox_id
                where o.buyer_id=? and a.outcome='UNKNOWN')
            """, Boolean.class, claim.buyer()));
        if (unknownWrite) {
            scheduleVerification(claim, "VERIFY_PENDING");
            return false;
        }
        finishDelete(claim);
        return true;
    }

    @Transactional
    void failDelete(DeleteClaim claim) {
        if (!ownsClaim(claim)) return;
        scheduleVerification(claim, hasUnknownWrite(claim.buyer()) ? "VERIFY_PENDING" : "DELETE_RETRY");
    }

    private boolean hasUnknownWrite(long buyer) {
        return Boolean.TRUE.equals(db.queryForObject("""
            select exists(select 1 from bb_memory_write_attempt a
              join bb_memory_outbox o on o.id=a.outbox_id
             where o.buyer_id=? and a.outcome='UNKNOWN')
            """, Boolean.class, buyer));
    }

    private void scheduleVerification(DeleteClaim claim, String state) {
        db.update("""
            update bb_memory_user_control
               set delete_state=?,delete_attempt_count=delete_attempt_count+1,
                   delete_next_attempt_at=now()+make_interval(secs => least(3600,power(2,least(delete_attempt_count,10))::int)),
                   delete_claim_token=null,delete_lease_until=null,updated_at=now()
             where buyer_id=? and delete_claim_token=?
               and delete_generation=?
            """, state, claim.buyer(), claim.token(), claim.generation());
    }

    private boolean ownsClaim(DeleteClaim claim) {
        return !db.queryForList("""
            select buyer_id from bb_memory_user_control
             where buyer_id=? and delete_claim_token=? and delete_generation=?
            """, Long.class, claim.buyer(), claim.token(), claim.generation()).isEmpty();
    }

    private void finishDelete(DeleteClaim claim) {
        Boolean account = db.queryForObject("""
            select account_delete_requested from bb_memory_user_control
             where buyer_id=? and delete_claim_token=? for update
            """, Boolean.class, claim.buyer(), claim.token());
        db.update("""
            update bb_memory_user_control
               set delete_state='DELETED',writes_blocked=account_delete_requested,
                   delete_next_attempt_at=null,delete_claim_token=null,delete_lease_until=null,updated_at=now()
             where buyer_id=?
            """, claim.buyer());
        audit(claim.buyer(), claim.buyer(), "DELETE_COMPLETE", "SUCCESS");
        if (Boolean.TRUE.equals(account)) {
            users.lockById(claim.buyer()).ifPresent(user -> {
                user.setEnabled(false);
                users.save(user);
            });
            refreshTokens.revokeAllForUser(claim.buyer(), Instant.now());
            audit(claim.buyer(), claim.buyer(), "ACCOUNT_DISABLED", "SUCCESS");
        }
    }

    @Transactional
    public Deletion status(Authentication authentication) {
        long buyer = requireBuyer(authentication);
        if (!enabled) return new Deletion("UNAVAILABLE");
        return new Deletion(db.query("select delete_state from bb_memory_user_control where buyer_id=?",
            (row, number) -> row.getString(1), buyer).stream().findFirst().orElse("ACTIVE"));
    }

    public boolean isDeleting(long buyer) {
        return !db.queryForList("""
            select delete_state from bb_memory_user_control where buyer_id=?
             and delete_state in ('DELETE_PENDING','DELETE_RETRY','VERIFY_PENDING')
            """, String.class, buyer).isEmpty();
    }

    private void audit(long actor, long buyer, String action, String result) {
        db.update("insert into bb_memory_audit(actor_id,buyer_id,action,result) values (?,?,?,?)",
            actor, buyer, action, result);
    }

    private long requireBuyer(Authentication authentication) {
        long id = actor(authentication);
        if (!identities.isCustomer(authentication)) throw denied();
        return id;
    }

    private void requireAdmin(Authentication authentication) {
        if (authentication == null || authentication.getAuthorities().stream()
            .noneMatch(authority -> authority.getAuthority().equals("ROLE_PLATFORM_ADMIN"))) throw denied();
    }

    private long actor(Authentication authentication) {
        return identities.resolveCustomerId(authentication)
            .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "error.auth.invalid_credentials"));
    }

    private ApiException denied() { return new ApiException(ErrorCode.FORBIDDEN, "error.auth.forbidden"); }
    private ApiException invalid() { return new ApiException(ErrorCode.INVALID_REQUEST, "error.validation"); }

    record DeleteClaim(long buyer, long generation, UUID token) {}
    public record Deletion(String state) {}
}
