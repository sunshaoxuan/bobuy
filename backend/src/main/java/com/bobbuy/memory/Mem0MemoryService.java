package com.bobbuy.memory;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import java.time.Duration;
import org.springframework.web.client.RestClient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@ConditionalOnProperty(name="bobbuy.mem0.enabled", havingValue="true")
public class Mem0MemoryService implements MemoryService {
    private final RestClient readClient;
    private final RestClient writeClient;
    private final PreferenceSanitizer sanitizer;
    public Mem0MemoryService(RestClient.Builder builder, PreferenceSanitizer sanitizer,
        @Value("${bobbuy.mem0.base-url:}") String baseUrl, @Value("${bobbuy.mem0.api-key:}") String apiKey) {
        this.sanitizer=sanitizer;
        if (baseUrl.isBlank() || apiKey.isBlank()) throw new IllegalStateException("Mem0 enabled without server configuration");
        SimpleClientHttpRequestFactory readTransport = new SimpleClientHttpRequestFactory();
        readTransport.setConnectTimeout(Duration.ofMillis(1500)); readTransport.setReadTimeout(Duration.ofMillis(1500));
        SimpleClientHttpRequestFactory writeTransport = new SimpleClientHttpRequestFactory();
        writeTransport.setConnectTimeout(Duration.ofMillis(1500)); writeTransport.setReadTimeout(Duration.ofSeconds(10));
        this.readClient=builder.clone().requestFactory(readTransport).baseUrl(baseUrl)
            .defaultHeader("X-API-Key",apiKey).defaultHeader(HttpHeaders.CONTENT_TYPE,MediaType.APPLICATION_JSON_VALUE).build();
        this.writeClient=builder.clone().requestFactory(writeTransport).baseUrl(baseUrl)
            .defaultHeader("X-API-Key",apiKey).defaultHeader(HttpHeaders.CONTENT_TYPE,MediaType.APPLICATION_JSON_VALUE).build();
    }
    public void write(long buyerId,long conversationId,String batch,List<String> buyer,List<String> support) {
        List<Map<String,String>> messages=new ArrayList<>();
        sanitizer.sanitize(buyer).forEach(v->messages.add(Map.of("role","user","content",v)));
        sanitizer.sanitize(support).forEach(v->messages.add(Map.of("role","assistant","content",v)));
        if(messages.isEmpty()) return;
        JsonNode response=writeClient.post().uri("/memories").body(Map.of("messages",messages,"user_id",MemoryService.externalUserId(buyerId),
            "agent_id","bobuy_support","run_id",String.valueOf(conversationId),"metadata",Map.of("batch_key",batch),"infer",true)).retrieve().body(JsonNode.class);
        if(response==null||(!response.isArray()&&!response.isObject()))throw new IllegalStateException("Invalid Mem0 write response");
    }
    public List<Fact> search(long buyerId,String query) {
        List<String> safe=sanitizer.sanitize(List.of(query==null?"":query));
        if(safe.isEmpty()) return list(buyerId);
        JsonNode n=readClient.post().uri("/search").body(Map.of("query",safe.get(0),"filters",MemoryService.userFilter(buyerId),"agent_id","bobuy_support","top_k",10,"threshold",0.3)).retrieve().body(JsonNode.class);
        return facts(n);
    }
    public List<Fact> list(long buyerId) { return facts(readClient.get().uri(u->u.path("/memories").queryParam("user_id",MemoryService.externalUserId(buyerId)).build()).retrieve().body(JsonNode.class)); }
    public void deleteUser(long buyerId) {
        writeClient.delete().uri("/entities/user/{id}",MemoryService.externalUserId(buyerId)).retrieve().toBodilessEntity();
        if (!list(buyerId).isEmpty()) throw new IllegalStateException("Mem0 deletion was not confirmed");
    }
    public boolean healthy(){ readClient.get().uri("/docs").retrieve().toBodilessEntity(); return true; }
    private List<Fact> facts(JsonNode root){ List<Fact> out=new ArrayList<>(); if(root==null)throw new IllegalStateException("Empty Mem0 response"); JsonNode rows=root.isArray()?root:root.get("results"); if(rows==null||!rows.isArray())rows=root.get("memories"); if(rows==null||!rows.isArray())throw new IllegalStateException("Invalid Mem0 response"); for(JsonNode n:rows){String id=n.path("id").asText();String fact=n.path("memory").asText(n.path("text").asText());if(id.isBlank()||fact.isBlank())throw new IllegalStateException("Invalid Mem0 fact");out.add(new Fact(id,fact,parse(n.path("updated_at").asText())));} return List.copyOf(out); }
    private Instant parse(String value){ try{return Instant.parse(value);}catch(Exception ignored){return null;} }
}
