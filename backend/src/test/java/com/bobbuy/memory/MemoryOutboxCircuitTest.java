package com.bobbuy.memory;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class MemoryOutboxCircuitTest {
    @Test
    void openCircuitDoesNotClaimOrConsumeQueuedAttempts() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        MemoryService memory = mock(MemoryService.class);
        MemoryCoordinator coordinator = mock(MemoryCoordinator.class);
        when(memory.permitsRequest()).thenReturn(false);

        new MemoryOutboxWorker(db, tx, memory, new PreferenceSanitizer(), coordinator, true).runOnce();

        verifyNoInteractions(db, tx, coordinator);
    }
}
