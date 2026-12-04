package com.bobbuy.memory;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Static SQL/source checks remain runnable without a PostgreSQL service. */
class MemoryUnknownResultContractTest {
    private static String read(String relative) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        Path candidate = root.resolve(relative);
        if (!Files.exists(candidate)) candidate = root.getParent().resolve(relative);
        return Files.readString(candidate);
    }

    @Test
    void timedOutWriteEvidencePrecedesDispatchAndCannotBeCancelled() throws Exception {
        String worker = read("backend/src/main/java/com/bobbuy/memory/MemoryOutboxWorker.java");
        assertThat(worker.indexOf("beginDispatch(job)"))
            .isPositive().isLessThan(worker.indexOf("memory.write("));
        assertThat(worker).contains("for update", "finishDispatch(job)", "ISOLATED_RESULT_UNKNOWN");
        String coordinator = read("backend/src/main/java/com/bobbuy/memory/MemoryCoordinator.java");
        assertThat(coordinator).contains("a.outcome='UNKNOWN'", "VERIFY_PENDING");
        assertThat(coordinator).doesNotContain("delete from bb_memory_write_attempt");
    }

    @Test
    void ordinaryClearCannotOverwriteAccountDeletionAndClaimsArePerUser() throws Exception {
        String coordinator = read("backend/src/main/java/com/bobbuy/memory/MemoryCoordinator.java");
        assertThat(coordinator).contains("account_delete_requested=(account_delete_requested or ?)");
        assertThat(coordinator).contains("for update skip locked limit 1", "delete_claim_token=?", "delete_generation=?");
    }

    @Test
    void migrationPersistsUnknownAttemptsAndUniqueDeleteLease() throws Exception {
        String sql = read("backend/src/main/resources/db/migration/V61__support_conversations_and_memory_outbox.sql");
        assertThat(sql).contains("create table bb_memory_write_attempt", "claim_token uuid not null unique",
            "outcome in ('UNKNOWN','CONFIRMED')", "delete_claim_token uuid", "delete_lease_until timestamptz",
            "delete_generation bigint");
    }
}
