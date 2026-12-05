package com.bobbuy.service;

import com.bobbuy.model.AiSystemSettings;
import com.bobbuy.repository.AiSystemSettingsRepository;
import com.bobbuy.util.EncryptionUtils;
import java.net.URI;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import jakarta.validation.constraints.*;

@Service
public class AiSystemSettingsService {
 public record Runtime(URI endpoint,String model,Optional<String> apiKey,long revision,boolean saved){
  @Override public String toString(){return "Runtime[endpoint="+endpoint+", model="+model+", apiKey=REDACTED, revision="+revision+", saved="+saved+"]";}
 }
 public record Attempt(boolean configured,Optional<String> content){}
 public record View(long revision,String endpoint,String model,boolean apiKeyStored,boolean secretKeyReady,boolean deploymentCredentialAvailable,Instant updatedAt){}
 public record Candidate(@Min(0) long revision,@NotBlank @Size(max=2048) String endpoint,
  @NotBlank @Size(max=255) String model,@Size(max=4096) String apiKey) { @Override public String toString(){return "AiCandidate[REDACTED]";} }
 public record Models(String endpoint,List<String> models){}
 public static final class Conflict extends RuntimeException{}
 private final AiSystemSettingsRepository repository;private final AiSettingsSecretCipher cipher;private final OpenAiCompatibleClient client;private final AuthService auth;
 private final String base;private final String model;private final String plain;private final String salt,nonce,ciphertext,tag,password;private final int iterations;private final Duration normalTimeout;
 public AiSystemSettingsService(AiSystemSettingsRepository repository,AiSettingsSecretCipher cipher,OpenAiCompatibleClient client,AuthService auth,
  @Value("${bobbuy.ai.llm.codex-bridge.url:}") String base,@Value("${bobbuy.ai.llm.codex-bridge.model:gpt-6.1-terra}") String model,
  @Value("${bobbuy.ai.llm.codex-bridge.api-key:}") String plain,@Value("${bobbuy.ai.llm.codex-bridge.secret.salt:}") String salt,
  @Value("${bobbuy.ai.llm.codex-bridge.secret.nonce:}") String nonce,@Value("${bobbuy.ai.llm.codex-bridge.secret.ciphertext:}") String ciphertext,
  @Value("${bobbuy.ai.llm.codex-bridge.secret.tag:}") String tag,@Value("${bobbuy.ai.secret.master-password:}") String password,
  @Value("${bobbuy.ai.llm.codex-bridge.secret.iterations:200000}") int iterations,
  @Value("${bobbuy.ai.llm.codex-bridge.timeout-seconds:120}") long timeout){
  this.repository=repository;this.cipher=cipher;this.client=client;this.auth=auth;this.base=base;this.model=model;this.plain=plain;this.salt=salt;this.nonce=nonce;this.ciphertext=ciphertext;this.tag=tag;this.password=password;this.iterations=iterations;this.normalTimeout=Duration.ofSeconds(Math.max(1,timeout));
 }
 /** One database read produces the immutable settings used for an entire inference call. */
 public Runtime runtime(){AiSystemSettings saved=repository.findById(1).orElse(null);
  if(saved!=null&&saved.revision>0&&!saved.endpoint.isBlank()&&!saved.model.isBlank())return runtime(saved);
  URI endpoint=canonicalDeployment();return new Runtime(endpoint,model,deploymentKey(endpoint),saved==null?0:saved.revision,false);
 }
 public boolean configured(){try{Runtime value=runtime();return value.endpoint()!=null&&!value.model().isBlank();}catch(RuntimeException ignored){return false;}}
 public Attempt completeOverride(String prompt){AiSystemSettings saved=repository.findById(1).orElse(null);
  if(!hasOverride(saved))return new Attempt(false,Optional.empty());
  Runtime value;
  try{value=runtime(saved);}catch(RuntimeException error){return new Attempt(true,Optional.empty());}
  try{return new Attempt(true,Optional.of(client.complete(value.endpoint(),value.apiKey().orElse(null),value.model(),prompt,4096,normalTimeout).content()));}
  catch(OpenAiCompatibleClient.Failure failure){return new Attempt(true,Optional.empty());}}
 public Optional<String> complete(String prompt){return completeOverride(prompt).content();}
 public View view(){AiSystemSettings saved=repository.findById(1).orElseGet(AiSystemSettings::new);Runtime active;
  try{URI deployed=canonicalDeployment();active=hasOverride(saved)?runtime(saved):new Runtime(deployed,model,deploymentKey(deployed),saved.revision,false);}catch(RuntimeException error){active=new Runtime(null,"",Optional.empty(),saved.revision,false);}
  return new View(saved.revision,active.endpoint()==null?"":active.endpoint().toString(),active.model(),saved.encryptedApiKey!=null,cipher.ready(),deploymentKey(active.endpoint()).isPresent(),hasOverride(saved)?saved.updatedAt:null);
 }
 public Models discover(String endpoint,String submittedKey){URI target=client.canonical(endpoint);AiSystemSettings current=repository.findById(1).orElse(null);String key=credentialForCandidate(target,submittedKey,current);
  return new Models(target.toString(),client.models(target,blankToNull(key),Duration.ofSeconds(15)).stream().map(OpenAiCompatibleClient.Model::id).toList());}
 @Transactional
 public View save(Candidate edit,Authentication authentication){AiSystemSettings current=repository.findById(1).orElseThrow(Conflict::new);URI endpoint=client.canonical(edit.endpoint());
  if(current.revision!=edit.revision())throw new Conflict();
  if(edit.model()==null||edit.model().isBlank()||edit.model().length()>255||hasCrlf(edit.model()))throw new OpenAiCompatibleClient.Failure("AI_MODEL_INVALID");
  String key=credentialForCandidate(endpoint,edit.apiKey(),current);List<String> models=client.models(endpoint,blankToNull(key),Duration.ofSeconds(15)).stream().map(OpenAiCompatibleClient.Model::id).toList();
  if(!models.contains(edit.model()))throw new OpenAiCompatibleClient.Failure("AI_MODEL_UNAVAILABLE");
  client.complete(endpoint,blankToNull(key),edit.model(),"Reply with exactly OK.",32,Duration.ofSeconds(20));
  String encrypted=null,keyId=null;
  if(key!=null&&!key.isBlank()&&!deploymentKey(endpoint).filter(key::equals).isPresent()){if(!cipher.ready())throw new IllegalStateException("AI_SETTINGS_KEY_UNAVAILABLE");encrypted=cipher.encrypt(key,context(endpoint));keyId=cipher.activeId();}
  long actor=auth.currentUser(authentication).id();Instant updatedAt=Instant.now();if(repository.replace(edit.revision(),endpoint.toString(),edit.model().trim(),encrypted,keyId,actor,updatedAt)!=1)throw new Conflict();
  return new View(edit.revision()+1,endpoint.toString(),edit.model().trim(),encrypted!=null,cipher.ready(),deploymentKey(endpoint).isPresent(),updatedAt);
 }
 @Transactional
 public View restore(long revision,Authentication authentication){AiSystemSettings current=repository.findById(1).orElseThrow(Conflict::new);
  if(current.revision!=revision)throw new Conflict();
  long actor=auth.currentUser(authentication).id();if(repository.replace(revision,"","",null,null,actor,Instant.now())!=1)throw new Conflict();
  URI endpoint=canonicalDeployment();
  return new View(revision+1,endpoint==null?"":endpoint.toString(),model,false,cipher.ready(),deploymentKey(endpoint).isPresent(),null);
 }
 private Runtime runtime(AiSystemSettings saved){URI endpoint=client.canonical(saved.endpoint);Optional<String> key;
  if(saved.encryptedApiKey!=null)key=Optional.of(cipher.decrypt(saved.encryptedApiKey,saved.keyId,context(endpoint)));else key=deploymentKey(endpoint);
  return new Runtime(endpoint,saved.model,key,saved.revision,true);
 }
 private static boolean hasOverride(AiSystemSettings saved){return saved!=null&&saved.revision>0&&saved.endpoint!=null&&!saved.endpoint.isBlank()&&saved.model!=null&&!saved.model.isBlank();}
 private String credentialForCandidate(URI endpoint,String submitted,AiSystemSettings current){
  if(submitted!=null&&!submitted.isEmpty()){if(submitted.length()>4096||hasCrlf(submitted))throw new OpenAiCompatibleClient.Failure("AI_CREDENTIAL_INVALID");return submitted;}
  if(current!=null&&current.revision>0&&endpoint.toString().equals(current.endpoint)&&current.encryptedApiKey!=null)return cipher.decrypt(current.encryptedApiKey,current.keyId,context(endpoint));
  return deploymentKey(endpoint).orElse(null);
 }
 private URI canonicalDeployment(){try{return base==null||base.isBlank()?null:client.canonical(base);}catch(RuntimeException error){return null;}}
 private Optional<String> deploymentKey(URI endpoint){URI configured=canonicalDeployment();if(endpoint==null||configured==null||!configured.equals(endpoint))return Optional.empty();
  if(plain!=null&&!plain.isBlank())return Optional.of(plain);if(password==null||password.isBlank()||salt==null||salt.isBlank()||nonce==null||nonce.isBlank()||ciphertext==null||ciphertext.isBlank()||tag==null||tag.isBlank())return Optional.empty();
  try{String value=EncryptionUtils.decrypt(password,salt,nonce,ciphertext,tag,iterations);return value==null||value.isBlank()?Optional.empty():Optional.of(value);}catch(Exception ignored){return Optional.empty();}}
 private static String context(URI endpoint){return "bobuy-ai-settings:v1:1:"+endpoint;}
 private static boolean hasCrlf(String value){return value.indexOf('\r')>=0||value.indexOf('\n')>=0;}
 private static String blankToNull(String value){return value==null||value.isBlank()?null:value;}
 public Duration normalTimeout(){return normalTimeout;}
}
