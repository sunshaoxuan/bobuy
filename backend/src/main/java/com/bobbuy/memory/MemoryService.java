package com.bobbuy.memory;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public interface MemoryService {
    record Fact(String id, String fact, Instant updatedAt) {}
    List<Fact> search(long buyerId, String query);
    List<Fact> list(long buyerId);
    void write(long buyerId, long conversationId, String stableBatchKey, List<String> buyerPreferences, List<String> necessarySupportContext);
    void deleteUser(long buyerId);
    boolean healthy();
    /** Whether a real business request may currently be attempted without consuming queued work. */
    default boolean permitsRequest() { return true; }
    static String externalUserId(long buyerId) { return "bobuy_" + buyerId; }
    static Map<String,Object> userFilter(long buyerId) { return Map.of("user_id", externalUserId(buyerId)); }
}
