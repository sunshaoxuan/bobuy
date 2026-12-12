package com.bobbuy.service;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleClientTest {
 @Test void canonicalEndpointRejectsUnsafeOrHeaderBearingValues(){var client=new OpenAiCompatibleClient(new ObjectMapper());
  assertEquals("https://api.example.test/v1",client.canonical("https://API.example.test/v1/").toString());
  for(String value:new String[]{"http://api.example.test/v1","https://user@api.example.test/v1","https://api.example.test/v1?next=x","https://api.example.test/v1\r\nX-Test: x"})
   assertThrows(OpenAiCompatibleClient.Failure.class,()->client.canonical(value));
 }
 @Test void canonicalPreservesEscapedRawPathWithoutDoubleEncodingAndRejectsNetworkPath(){var client=new OpenAiCompatibleClient(new ObjectMapper());
  String safe="https://API.example.test/v1/a%20b/%2Fkeep";
  assertEquals("https://api.example.test/v1/a%20b/%2Fkeep",client.canonical(safe).toASCIIString());
  assertEquals(client.canonical(safe),client.canonical(client.canonical(safe).toASCIIString()));
  assertThrows(OpenAiCompatibleClient.Failure.class,()->client.canonical("https://api.example.test//evil.example/v1"));
 }
 @Test void modelListDeduplicatesIdenticalEntriesAndRejectsRoleOrNonTextIds()throws Exception{var mapper=new ObjectMapper();var client=new OpenAiCompatibleClient(mapper);
  assertEquals(List.of(new OpenAiCompatibleClient.Model("text")),client.parseModels(mapper.readTree("{\"data\":[{\"id\":\"text\",\"object\":\"model\"},{\"id\":\"text\",\"object\":\"model\"}]}")));
  for(String json:new String[]{"{\"data\":[{\"id\":\"x\",\"role\":\"assistant\"}]}","{\"data\":[{\"id\":7}]}","{\"data\":[{\"id\":\"\"}]}"})
   assertThrows(OpenAiCompatibleClient.Failure.class,()->client.parseModels(mapper.readTree(json)));
 }
 @Test void oneChatRequestCarriesTextOrImagesForTheSameModel()throws Exception{
  var client=new OpenAiCompatibleClient(new ObjectMapper());
  var text=client.chatRequest("gpt-6.3-astra","hello",List.of(),32);
  assertEquals("hello",text.path("messages").path(0).path("content").asText());
  assertEquals("gpt-6.3-astra",text.path("model").asText());
  var vision=client.chatRequest("gpt-6.3-astra","see",List.of("eA=="),32);
  assertEquals("see",vision.path("messages").path(0).path("content").path(0).path("text").asText());
  assertEquals("data:image/png;base64,eA==",vision.path("messages").path(0).path("content").path(1).path("image_url").path("url").asText());
  assertEquals("data:image/jpeg;base64,/9j/abc",OpenAiCompatibleClient.imageUrl("/9j/abc"));
  assertEquals("line",OpenAiCompatibleClient.messageText(new ObjectMapper().readTree("[{\"type\":\"text\",\"text\":\"line\"}]")));
  assertThrows(OpenAiCompatibleClient.Failure.class,()->client.chatRequest("gpt-6.3-astra","see",List.of("a","b","c","d","e"),32));
 }
 @Test void addressPolicyRejectsPrivateAndSpecialRanges()throws Exception{
  for(String value:new String[]{"127.0.0.1","10.0.0.1","100.64.0.1","169.254.1.2","172.16.0.1","192.168.1.1","192.88.99.1","198.18.0.1","203.0.113.1","224.0.0.1","::1","fc00::1","2001:2::1","2001:db8::1","2002:0808:0808::1"})
   assertFalse(OpenAiCompatibleClient.isPublic(InetAddress.getByName(value)),value);
  assertTrue(OpenAiCompatibleClient.isPublic(InetAddress.getByName("8.8.8.8")));
 }
}
