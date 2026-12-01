package com.bobbuy.memory;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class Mem0MemoryService implements MemoryService {
    private final RestClient client;
    private final PreferenceSanitizer sanitizer;
    public Mem0MemoryService(RestClient.Builder builder, PreferenceSanitizer sanitizer,
        @Value("${bobbuy.mem0.base-url:}") String baseUrl, @Value("${bobbuy.mem0.api-key:}") String apiKey) {
        this.sanitizer=sanitizer;
        this.client=builder.baseUrl(baseUrl.isBlank()?"http://127.0.0.1:9":baseUrl)
            .defaultHeader("X-API-Key",apiKey).defaultHeader(HttpHeaders.CONTENT_TYPE,MediaType.APPLICATION_JSON_VALUE).build();
    }
    public void write(long buyerId,long conversationId,String batch,List<String> buyer,List<String> support) {
        List<Map<String,String>> messages=new ArrayList<>();
        sanitizer.sanitize(buyer).forEach(v->messages.add(Map.of("role","user","content",v)));
        sanitizer.sanitize(support).forEach(v->messages.add(Map.of("role","assistant","content",v)));
        if(messages.isEmpty()) return;
        client.post().uri("/memories").body(Map.of("messages",messages,"user_id",externalUserId(buyerId),
            "agent_id","bobuy_support","run_id",String.valueOf(conversationId),"metadata",Map.of("batch_key",batch),"infer",true)).retrieve().toBodilessEntity();
    }
    public List<Fact> search(long buyerId,String query) {
        List<String> safe=sanitizer.sanitize(List.of(query==null?"":query));
        if(safe.isEmpty()) return list(buyerId);
        JsonNode n=client.post().uri("/search").body(Map.of("query",safe.get(0),"filters",userFilter(buyerId),"top_k",10,"threshold",0.3)).retrieve().body(JsonNode.class);
        return facts(n);
    }
    public List<Fact> list(long buyerId) { return facts(client.get().uri(u->u.path("/memories").queryParam("user_id",externalUserId(buyerId)).build()).retrieve().body(JsonNode.class)); }
    public void deleteUser(long buyerId) { client.delete().uri("/entities/user/{id}",externalUserId(buyerId)).retrieve().toBodilessEntity(); }
    public boolean healthy(){ client.get().uri("/docs").retrieve().toBodilessEntity(); return true; }
    private List<Fact> facts(JsonNode root){ List<Fact> out=new ArrayList<>(); if(root==null)return out; JsonNode rows=root.isArray()?root:root.path("results"); if(!rows.isArray())rows=root.path("memories"); for(JsonNode n:rows)out.add(new Fact(n.path("id").asText(),n.path("memory").asText(n.path("text").asText()),parse(n.path("updated_at").asText()))); return out; }
    private Instant parse(String value){ try{return Instant.parse(value);}catch(Exception ignored){return null;} }
}
