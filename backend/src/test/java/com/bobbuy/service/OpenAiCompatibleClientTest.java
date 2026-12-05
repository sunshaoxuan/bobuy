package com.bobbuy.service;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleClientTest {
 @Test void canonicalEndpointRejectsUnsafeOrHeaderBearingValues(){var client=new OpenAiCompatibleClient(new ObjectMapper());
  assertEquals("https://api.example.test/v1",client.canonical("https://API.example.test/v1/").toString());
  for(String value:new String[]{"http://api.example.test/v1","https://user@api.example.test/v1","https://api.example.test/v1?next=x","https://api.example.test/v1\r\nX-Test: x"})
   assertThrows(OpenAiCompatibleClient.Failure.class,()->client.canonical(value));
 }
 @Test void addressPolicyRejectsPrivateAndSpecialRanges()throws Exception{
  for(String value:new String[]{"127.0.0.1","10.0.0.1","100.64.0.1","169.254.1.2","172.16.0.1","192.168.1.1","198.18.0.1","203.0.113.1","224.0.0.1","::1","fc00::1","2001:db8::1"})
   assertFalse(OpenAiCompatibleClient.isPublic(InetAddress.getByName(value)),value);
  assertTrue(OpenAiCompatibleClient.isPublic(InetAddress.getByName("8.8.8.8")));
 }
}
