package com.bobbuy.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import com.bobbuy.model.AiSystemSettings;
import com.bobbuy.repository.AiSystemSettingsRepository;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

class AiSystemSettingsServiceTest {
 @Test void runtimeReadsSettingsOnceAndUsesNormalOutputBudget(){
  var repository=mock(AiSystemSettingsRepository.class);var cipher=mock(AiSettingsSecretCipher.class);var client=mock(OpenAiCompatibleClient.class);var auth=mock(AuthService.class);
  AiSystemSettings row=new AiSystemSettings();row.revision=7;row.endpoint="https://public.example.test/v1";row.model="primary";row.encryptedApiKey="cipher";row.keyId="k1";
  when(repository.findById(1)).thenReturn(Optional.of(row));when(client.canonical(row.endpoint)).thenReturn(URI.create(row.endpoint));when(cipher.decrypt(any(),any(),any())).thenReturn("saved-key");
  when(client.complete(any(),eq("saved-key"),eq("primary"),eq("hello"),eq(4096),any(Duration.class))).thenReturn(new OpenAiCompatibleClient.Completion("response longer than thirty two tokens is allowed"));
  var service=service(repository,cipher,client,auth,"https://baseline.example.test/v1","deployment-key");
  assertTrue(service.complete("hello").isPresent());verify(repository,times(1)).findById(1);verify(client).complete(any(),eq("saved-key"),eq("primary"),eq("hello"),eq(4096),any());
 }
 @Test void changedEndpointNeverReceivesOldOrDeploymentCredential(){
  var repository=mock(AiSystemSettingsRepository.class);var cipher=mock(AiSettingsSecretCipher.class);var client=mock(OpenAiCompatibleClient.class);var auth=mock(AuthService.class);
  AiSystemSettings row=new AiSystemSettings();row.revision=4;row.endpoint="https://old.example.test/v1";row.model="old";row.encryptedApiKey="cipher";row.keyId="k1";
  when(repository.findById(1)).thenReturn(Optional.of(row));URI fresh=URI.create("https://new.example.test/v1");when(client.canonical(fresh.toString())).thenReturn(fresh);when(client.models(eq(fresh),isNull(),any())).thenReturn(List.of(new OpenAiCompatibleClient.Model("new")));
  var service=service(repository,cipher,client,auth,"https://baseline.example.test/v1","deployment-key");
  assertEquals(List.of("new"),service.discover(fresh.toString(),"").models());verify(cipher,never()).decrypt(any(),any(),any());verify(client).models(eq(fresh),isNull(),any());
 }
 @Test void sameEndpointKeepsStoredCredentialDuringDiscovery(){
  var repository=mock(AiSystemSettingsRepository.class);var cipher=mock(AiSettingsSecretCipher.class);var client=mock(OpenAiCompatibleClient.class);var auth=mock(AuthService.class);
  AiSystemSettings row=new AiSystemSettings();row.revision=4;row.endpoint="https://same.example.test/v1";row.model="old";row.encryptedApiKey="cipher";row.keyId="k1";
  URI endpoint=URI.create(row.endpoint);when(repository.findById(1)).thenReturn(Optional.of(row));when(client.canonical(row.endpoint)).thenReturn(endpoint);when(cipher.decrypt(any(),any(),any())).thenReturn("old-key");when(client.models(endpoint,"old-key",Duration.ofSeconds(15))).thenReturn(List.of(new OpenAiCompatibleClient.Model("old")));
  var service=service(repository,cipher,client,auth,"https://baseline.example.test/v1","deployment-key");
  assertEquals(List.of("old"),service.discover(row.endpoint,"").models());verify(client).models(endpoint,"old-key",Duration.ofSeconds(15));
 }
 @Test void restoreSuppliesTypedUpdateInstant(){
  var repository=mock(AiSystemSettingsRepository.class);var cipher=mock(AiSettingsSecretCipher.class);var client=mock(OpenAiCompatibleClient.class);var auth=mock(AuthService.class);
  AiSystemSettings row=new AiSystemSettings();row.revision=4;when(repository.findById(1)).thenReturn(Optional.of(row));when(repository.replace(eq(4L),eq(""),eq(""),isNull(),isNull(),anyLong(),any(Instant.class))).thenReturn(1);
  var user = new AuthService.UserProfile(1000L, "fixture", "Fixture Admin", Set.of(), null, false, true);
  when(auth.currentUser(null)).thenReturn(user);
  service(repository,cipher,client,auth,"","").restore(4,null);
  verify(repository).replace(eq(4L),eq(""),eq(""),isNull(),isNull(),eq(1000L),any(Instant.class));
 }
 @Test void baselineUsesOneModelForTextAndVisionAndDoesNotFallThroughAfterFailure(){
  var repository=mock(AiSystemSettingsRepository.class);var cipher=mock(AiSettingsSecretCipher.class);var client=mock(OpenAiCompatibleClient.class);var auth=mock(AuthService.class);
  when(repository.findById(1)).thenReturn(Optional.empty());URI base=URI.create("https://baseline.example.test/v1");when(client.canonical(base.toString())).thenReturn(base);
  when(client.complete(eq(base),eq("deployment-key"),eq(AiSystemSettingsService.BASELINE_MODEL),eq("hello"),eq(4096),any())).thenReturn(new OpenAiCompatibleClient.Completion("ok"));
  when(client.complete(eq(base),eq("deployment-key"),eq("gpt-6.3-astra"),eq("see"),eq(List.of("img")),eq(4096),any())).thenThrow(new OpenAiCompatibleClient.Failure("AI_UPSTREAM_FAILED"));
  var service=new AiSystemSettingsService(repository,cipher,client,auth,base.toString(),AiSystemSettingsService.BASELINE_MODEL,"deployment-key","","","","","",200000,120);
  assertEquals("gpt-6.3-astra",AiSystemSettingsService.BASELINE_MODEL);
  assertEquals(Optional.of("gpt-6.3-astra"),service.activeModelName());
  assertEquals("ok",service.complete("hello").orElseThrow());
  var vision=service.completeOverride("see",List.of("img"));
  assertTrue(vision.configured());assertTrue(vision.content().isEmpty());
  verify(client).complete(eq(base),eq("deployment-key"),eq("gpt-6.3-astra"),eq("see"),eq(List.of("img")),eq(4096),any());
 }
 @Test void savedSettingsSendImagesToTheSameEndpointModelAndCredential(){
  var repository=mock(AiSystemSettingsRepository.class);var cipher=mock(AiSettingsSecretCipher.class);var client=mock(OpenAiCompatibleClient.class);var auth=mock(AuthService.class);
  AiSystemSettings row=new AiSystemSettings();row.revision=7;row.endpoint="https://public.example.test/v1";row.model="gpt-6.3-astra";row.encryptedApiKey="cipher";row.keyId="k1";
  URI endpoint=URI.create(row.endpoint);when(repository.findById(1)).thenReturn(Optional.of(row));when(client.canonical(row.endpoint)).thenReturn(endpoint);when(cipher.decrypt(any(),any(),any())).thenReturn("saved-key");
  when(client.complete(eq(endpoint),eq("saved-key"),eq("gpt-6.3-astra"),eq("see"),eq(List.of("data:image/png;base64,eA==")),eq(4096),any())).thenReturn(new OpenAiCompatibleClient.Completion("seen"));
  var service=service(repository,cipher,client,auth,"https://baseline.example.test/v1","deployment-key");
  assertEquals("seen",service.completeOverride("see",List.of("data:image/png;base64,eA==")).content().orElseThrow());
  assertEquals(Optional.of(new AiSystemSettingsService.Selection(endpoint,"gpt-6.3-astra",true)),service.savedSelection());
  verify(client,never()).canonical("https://baseline.example.test/v1");
 }
 @Test void localHttpBaselineStaysUnconfiguredSoLocalProvidersRemainAvailable(){
  var repository=mock(AiSystemSettingsRepository.class);var cipher=mock(AiSettingsSecretCipher.class);var client=mock(OpenAiCompatibleClient.class);var auth=mock(AuthService.class);
  when(repository.findById(1)).thenReturn(Optional.empty());when(client.canonical("http://127.0.0.1:9/v1")).thenThrow(new OpenAiCompatibleClient.Failure("AI_ENDPOINT_INVALID"));
  var service=new AiSystemSettingsService(repository,cipher,client,auth,"http://127.0.0.1:9/v1",AiSystemSettingsService.BASELINE_MODEL,"local-key","","","","","",200000,120);
  assertFalse(service.completeOverride("hi").configured());assertTrue(service.activeModelName().isEmpty());
  verify(client,never()).complete(any(),any(),any(),any(),anyInt(),any());
 }
 private AiSystemSettingsService service(AiSystemSettingsRepository repository,AiSettingsSecretCipher cipher,OpenAiCompatibleClient client,AuthService auth,String base,String key){
  return new AiSystemSettingsService(repository,cipher,client,auth,base,"baseline",key,"","","","","",200000,120);
 }
}
