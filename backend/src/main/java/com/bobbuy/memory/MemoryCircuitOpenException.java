package com.bobbuy.memory;

/** A recognizable, retryable rejection which guarantees that no Mem0 request was sent. */
public final class MemoryCircuitOpenException extends RuntimeException {
    public MemoryCircuitOpenException(Throwable cause) {
        super("External memory is temporarily unavailable", cause);
    }
}
