package com.bobbuy.memory;

import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Explicit fail-closed degradation: no network access and no pretend-empty deletes. */
@Service
@ConditionalOnProperty(name="bobbuy.mem0.enabled", havingValue="false", matchIfMissing=true)
public class DisabledMemoryService implements MemoryService {
    private IllegalStateException unavailable(){return new IllegalStateException("External memory is disabled");}
    public List<Fact> search(long buyerId,String query){throw unavailable();}
    public List<Fact> list(long buyerId){throw unavailable();}
    public void write(long buyerId,long conversationId,String key,List<String> buyer,List<String> support){throw unavailable();}
    public void deleteUser(long buyerId){throw unavailable();}
    public boolean healthy(){return false;}
}
