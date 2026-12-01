package com.bobbuy.memory;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Leases database work briefly; all Mem0 calls happen after locks are released. */
@Component
public class MemoryOutboxWorker implements SmartLifecycle {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final MemoryService memory;
    private final PreferenceSanitizer sanitizer;
    private final MemoryCoordinator coordinator;
    private final boolean enabled;
    private final AtomicBoolean running = new AtomicBoolean();
    private ScheduledExecutorService scheduler;

    public MemoryOutboxWorker(JdbcTemplate db, TransactionTemplate tx, MemoryService memory,
                              PreferenceSanitizer sanitizer, MemoryCoordinator coordinator,
                              @Value("${bobbuy.mem0.enabled:false}") boolean enabled) {
        this.db = db;
        this.tx = tx;
        this.memory = memory;
        this.sanitizer = sanitizer;
        this.coordinator = coordinator;
        this.enabled = enabled;
    }

    public void runOnce() {
        if (!enabled || !memory.permitsRequest()) return;
        try {
            MemoryCoordinator.DeleteClaim deletion = tx.execute(ignored -> coordinator.claimDeletion());
            if (deletion != null) processDelete(deletion);
            if (!memory.permitsRequest()) return;
            Job job = tx.execute(ignored -> claim());
            if (job != null) process(job);
        } catch (Exception tickFailure) { /* A later scheduled tick may retry local database work. */ }
    }

    private void process(Job job) {
        try {
            List<Row> rows = db.query("""
                select sender_type,content from bb_support_message
                 where conversation_id=? and id between ? and ? order by id
                """, (row, number) -> new Row(row.getString(1), row.getString(2)),
                job.conversation(), job.fromId(), job.throughId());
            List<String> buyer = new ArrayList<>();
            List<String> support = new ArrayList<>();
            for (Row row : rows) ("BUYER".equals(row.sender()) ? buyer : support).add(row.text());
            List<String> safeBuyer = sanitizer.sanitize(buyer);
            List<String> safeSupport = sanitizer.sanitize(support);
            if (!safeBuyer.isEmpty() || !safeSupport.isEmpty()) {
                // Persist evidence before dispatch. A timeout, process death, cancellation,
                // or expired lease cannot prove that the remote synchronous POST stopped.
                Boolean dispatch = tx.execute(ignored -> beginDispatch(job));
                if (!Boolean.TRUE.equals(dispatch)) return;
                memory.write(job.buyer(), job.conversation(), job.key(), safeBuyer, safeSupport);
                tx.executeWithoutResult(ignored -> finishDispatch(job));
                return;
            }
            tx.executeWithoutResult(ignored -> db.update("""
                update bb_memory_outbox set state='DONE',completed_at=now(),lease_until=null,claim_token=null
                 where id=? and state='LEASED' and claim_token=?
                """, job.id(), job.token()));
        } catch (MemoryCircuitOpenException open) {
            // Permission was lost between the pre-claim check and dispatch. No HTTP request was sent:
            // restore the queue exactly and remove the provisional UNKNOWN evidence.
            tx.executeWithoutResult(ignored -> {
                db.update("delete from bb_memory_write_attempt where claim_token=? and outcome='UNKNOWN'", job.token());
                db.update("""
                    update bb_memory_outbox set state='RETRY',attempt_count=attempt_count-1,
                           next_attempt_at=now(),lease_until=null,claim_token=null,last_error_code='MEM0_CIRCUIT_OPEN'
                     where id=? and claim_token=?
                    """, job.id(), job.token());
            });
        } catch (Exception failure) {
            tx.executeWithoutResult(ignored -> db.update("""
                update bb_memory_outbox
                   set state=case when attempt_count>=4 then 'FAILED' else 'RETRY' end,
                       next_attempt_at=now()+make_interval(secs => power(2,least(attempt_count,10))::int),
                       lease_until=null,claim_token=null,last_error_code='MEM0_RESULT_UNKNOWN'
                 where id=? and claim_token=?
                """, job.id(), job.token()));
        }
    }

    /** The user row serializes dispatch with isolation; validation and UNKNOWN evidence commit together. */
    private boolean beginDispatch(Job job) {
        db.queryForObject("select buyer_id from bb_memory_user_control where buyer_id=? for update", Long.class, job.buyer());
        Boolean valid = db.queryForObject("""
            select exists(select 1 from bb_memory_outbox o join bb_memory_user_control u on u.buyer_id=o.buyer_id
             where o.id=? and o.buyer_id=? and o.generation=u.generation and not u.writes_blocked
               and o.state='LEASED' and o.claim_token=?)
            """, Boolean.class, job.id(), job.buyer(), job.token());
        if (!Boolean.TRUE.equals(valid)) return false;
        return db.update("""
            insert into bb_memory_write_attempt(outbox_id,claim_token,outcome)
            values (?,?,'UNKNOWN') on conflict (claim_token) do nothing
            """, job.id(), job.token()) == 1;
    }

    private void finishDispatch(Job job) {
        db.queryForObject("select buyer_id from bb_memory_user_control where buyer_id=? for update", Long.class, job.buyer());
        Boolean currentGeneration = db.queryForObject("""
            select exists(select 1 from bb_memory_user_control u join bb_memory_outbox o on o.buyer_id=u.buyer_id
             where u.buyer_id=? and u.generation=o.generation and not u.writes_blocked
               and o.id=? and o.state='LEASED' and o.claim_token=?)
            """, Boolean.class, job.buyer(), job.id(), job.token());
        if (Boolean.TRUE.equals(currentGeneration)) {
            db.update("update bb_memory_write_attempt set outcome='CONFIRMED',confirmed_at=now() where claim_token=? and outcome='UNKNOWN'", job.token());
            db.update("update bb_memory_outbox set state='DONE',completed_at=now(),lease_until=null,claim_token=null where id=? and state='LEASED' and claim_token=?", job.id(), job.token());
        } else {
            db.update("update bb_memory_outbox set state='FAILED',lease_until=null,claim_token=null,last_error_code='ISOLATED_RESULT_UNKNOWN' where id=? and claim_token=?", job.id(), job.token());
        }
    }

    private Job claim() {
        db.update("""
            update bb_memory_outbox set state='FAILED',lease_until=null,claim_token=null,
                   last_error_code='LEASE_RESULT_UNKNOWN'
             where state='LEASED' and lease_until<now() and attempt_count>=4
            """);
        List<Job> jobs = db.query("""
            select o.id,o.conversation_id,o.buyer_id,o.from_message_id,o.through_message_id,o.stable_batch_key
              from bb_memory_outbox o
              join bb_memory_user_control u on u.buyer_id=o.buyer_id
               and u.generation=o.generation and not u.writes_blocked
             where ((o.state in ('PENDING','RETRY') and o.attempt_count<4
                     and o.next_attempt_at<=now() and o.due_at<=now())
                 or (o.state='LEASED' and o.attempt_count<4 and o.lease_until<now()))
             order by o.id for update skip locked limit 1
            """, (row, number) -> new Job(row.getLong(1), row.getLong(2), row.getLong(3),
                row.getLong(4), row.getLong(5), row.getString(6), null));
        if (jobs.isEmpty()) return null;
        Job job = jobs.get(0);
        UUID token = UUID.randomUUID();
        db.update("""
            update bb_memory_outbox set state='LEASED',attempt_count=attempt_count+1,
                   lease_until=now()+interval '2 minutes',claim_token=? where id=?
            """, token, job.id());
        return new Job(job.id(), job.conversation(), job.buyer(), job.fromId(), job.throughId(), job.key(), token);
    }

    private void processDelete(MemoryCoordinator.DeleteClaim claim) {
        try {
            // Mem0MemoryService performs synchronous DELETE followed by a strict GET.
            memory.deleteUser(claim.buyer());
            coordinator.confirmDelete(claim);
        } catch (MemoryCircuitOpenException open) {
            db.update("""
                update bb_memory_user_control set delete_claim_token=null,delete_lease_until=null
                 where buyer_id=? and delete_claim_token=? and delete_generation=?
                """, claim.buyer(), claim.token(), claim.generation());
        } catch (Exception failure) {
            coordinator.failDelete(claim);
        }
    }

    public void start() {
        if (!enabled || !running.compareAndSet(false, true)) return;
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "memory-outbox");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(this::runOnce, 1000, 5000, TimeUnit.MILLISECONDS);
    }

    public void stop() {
        running.set(false);
        if (scheduler != null) scheduler.shutdownNow();
    }

    public boolean isRunning() { return running.get(); }
    public int getPhase() { return Integer.MAX_VALUE - 50; }

    private record Job(long id, long conversation, long buyer, long fromId, long throughId,
                       String key, UUID token) {}
    private record Row(String sender, String text) {}
}
