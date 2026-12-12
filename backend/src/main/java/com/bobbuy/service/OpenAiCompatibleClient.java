package com.bobbuy.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.apache.hc.client5.http.config.*;
import org.apache.hc.client5.http.impl.classic.*;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.SSLConnectionSocketFactoryBuilder;
import org.apache.hc.core5.http.*;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;

/** Bounded, non-redirecting and DNS-pinned transport for administrator supplied HTTPS endpoints. */
@Component
public class OpenAiCompatibleClient {
 public static final int MAX_MODELS=500;
 private final ObjectMapper json;
 public OpenAiCompatibleClient(ObjectMapper json){this.json=json;}
 public record Model(String id){}
 public record Completion(String content){}
 public static final class Failure extends RuntimeException { public final String code; Failure(String code){super(code);this.code=code;} }

 public URI canonical(String input){
  try{
   if(input==null||input.isBlank()||input.length()>2048||crlf(input))throw fail("AI_ENDPOINT_INVALID");
   URI parsed=URI.create(input.trim());
   if(parsed.getRawPath()!=null&&parsed.getRawPath().startsWith("//"))throw fail("AI_ENDPOINT_INVALID");
   URI uri=parsed.normalize();
   if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null)throw fail("AI_ENDPOINT_INVALID");
   if(uri.getPort()==0||uri.getPort()>65535)throw fail("AI_ENDPOINT_INVALID");
   String path=uri.getRawPath()==null?"":uri.getRawPath(); while(path.endsWith("/")&&path.length()>1)path=path.substring(0,path.length()-1);
   String host=uri.getHost().toLowerCase(Locale.ROOT);
   String authority=(host.indexOf(':')>=0?"["+host+"]":host)+(uri.getPort()<0?"":":"+uri.getPort());
   return URI.create("https://"+authority+path);
  }catch(Failure error){throw error;}catch(Exception error){throw fail("AI_ENDPOINT_INVALID");}
 }
 public List<Model> models(URI base,String key,Duration timeout){
  JsonNode root=request(child(base,"models"),key,null,timeout,1024*1024);
  return parseModels(root);
 }
 List<Model> parseModels(JsonNode root){
  JsonNode data=root.path("data");if(!data.isArray()||data.size()>MAX_MODELS)throw fail("AI_MODELS_INVALID");
  List<Model> result=new ArrayList<>();Set<String> unique=new HashSet<>();
  for(JsonNode item:data){
   if(!item.isObject()||item.has("role")||item.has("messages")||item.has("content"))throw fail("AI_MODELS_INVALID");
   if(item.has("object")&&(!item.get("object").isTextual()||!"model".equals(item.get("object").textValue())))throw fail("AI_MODELS_INVALID");
   JsonNode idNode=item.get("id");
   if(idNode==null||!idNode.isTextual())throw fail("AI_MODELS_INVALID");
   String id=idNode.textValue().trim();if(id.isEmpty()||id.length()>255||crlf(id))throw fail("AI_MODELS_INVALID");
   if(unique.add(id))result.add(new Model(id));
  }
  return List.copyOf(result);
 }
 public Completion complete(URI base,String key,String model,String prompt,int maxTokens,Duration timeout){
  return complete(base,key,model,prompt,List.of(),maxTokens,timeout);
 }
 public Completion complete(URI base,String key,String model,String prompt,List<String> images,int maxTokens,Duration timeout){
  ObjectNode body=chatRequest(model,prompt,images,maxTokens);
  JsonNode root=request(child(base,"chat/completions"),key,body,timeout,8*1024*1024);
  JsonNode choices=root.path("choices");if(!choices.isArray()||choices.size()!=1)throw fail("AI_RESPONSE_INVALID");
  String content=messageText(choices.path(0).path("message").path("content"));if(content.isBlank())throw fail("AI_RESPONSE_INVALID");
  return new Completion(content);
 }
 ObjectNode chatRequest(String model,String prompt,List<String> images,int maxTokens){
  if(model==null||model.isBlank()||model.length()>255||crlf(model)||prompt==null||prompt.length()>100_000)throw fail("AI_REQUEST_INVALID");
  ObjectNode body=json.createObjectNode();body.put("model",model);body.put("max_tokens",maxTokens);body.put("stream",false);
  ArrayNode messages=body.putArray("messages");List<String> frames=images==null?List.of():images;
  if(frames.isEmpty())messages.addObject().put("role","user").put("content",prompt);
  else{if(frames.size()>4)throw fail("AI_REQUEST_INVALID");
   ArrayNode content=messages.addObject().put("role","user").putArray("content");content.addObject().put("type","text").put("text",prompt);
   for(String image:frames){if(image==null||image.isBlank()||image.length()>16*1024*1024||crlf(image))throw fail("AI_REQUEST_INVALID");
    content.addObject().put("type","image_url").set("image_url",json.createObjectNode().put("url",imageUrl(image)));}}
  return body;
 }
 static String messageText(JsonNode node){
  if(node==null||node.isNull())return "";
  if(node.isTextual())return node.asText("");
  if(!node.isArray())return "";
  StringBuilder text=new StringBuilder();
  for(JsonNode part:node){String piece=part.path("text").asText("");if(piece.isBlank())continue;if(!text.isEmpty())text.append('\n');text.append(piece);}
  return text.toString();
 }
 static String imageUrl(String image){
  if(image.regionMatches(true,0,"data:",0,5)||image.regionMatches(true,0,"http://",0,7)||image.regionMatches(true,0,"https://",0,8))return image;
  String type=image.startsWith("/9j/")?"jpeg":"png";
  if(image.startsWith("UklGR")&&image.length()>=16){try{byte[] header=Base64.getDecoder().decode(image.substring(0,16));
   if(header.length>=12&&header[8]=='W'&&header[9]=='E'&&header[10]=='B'&&header[11]=='P')type="webp";}catch(IllegalArgumentException ignored){}}
  return "data:image/"+type+";base64,"+image;
 }
 private JsonNode request(URI uri,String key,JsonNode body,Duration timeout,int limit){
  if(key!=null&&(key.length()>4096||crlf(key)))throw fail("AI_CREDENTIAL_INVALID");
  try(var client=client(uri.getHost(),timeout)){
   var request=new org.apache.hc.client5.http.classic.methods.HttpUriRequestBase(body==null?"GET":"POST",uri);
   request.setHeader(HttpHeaders.ACCEPT,"application/json");if(key!=null&&!key.isBlank())request.setHeader(HttpHeaders.AUTHORIZATION,"Bearer "+key);
   if(body!=null){request.setHeader(HttpHeaders.CONTENT_TYPE,"application/json");request.setEntity(new StringEntity(json.writeValueAsString(body),ContentType.APPLICATION_JSON));}
   return client.execute(request,response->{int status=response.getCode();byte[] bytes=read(response.getEntity(),limit);
    if(status<200||status>=300)throw fail(status==401||status==403?"AI_AUTH_FAILED":"AI_UPSTREAM_FAILED");
    try{return json.readTree(bytes);}catch(Exception error){throw fail("AI_RESPONSE_INVALID");}});
  }catch(Failure error){throw error;}catch(Exception error){throw fail("AI_CONNECTION_FAILED");}
 }
 private CloseableHttpClient client(String expectedHost,Duration duration)throws Exception{
  InetAddress[] pinned=resolvePublic(expectedHost);
  org.apache.hc.client5.http.DnsResolver dns=new org.apache.hc.client5.http.DnsResolver(){
   @Override public InetAddress[] resolve(String host)throws UnknownHostException{if(!expectedHost.equalsIgnoreCase(host))throw new UnknownHostException();return pinned.clone();}
   @Override public String resolveCanonicalHostname(String host)throws UnknownHostException{if(!expectedHost.equalsIgnoreCase(host))throw new UnknownHostException();return expectedHost;}
  };
  var tls=SSLConnectionSocketFactoryBuilder.create().useSystemProperties().build();
  var manager=PoolingHttpClientConnectionManagerBuilder.create().setDnsResolver(dns).setSSLSocketFactory(tls)
   .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.of(duration)).setSocketTimeout(Timeout.of(duration)).build()).build();
  var config=RequestConfig.custom().setRedirectsEnabled(false).setConnectionRequestTimeout(Timeout.of(duration)).setResponseTimeout(Timeout.of(duration)).build();
  return HttpClients.custom().setConnectionManager(manager).setDefaultRequestConfig(config).disableRedirectHandling().disableAutomaticRetries().build();
 }
 static InetAddress[] resolvePublic(String host)throws UnknownHostException{
  InetAddress[] addresses=InetAddress.getAllByName(host);if(addresses.length==0)throw new UnknownHostException();
  for(InetAddress address:addresses)if(!isPublic(address))throw new UnknownHostException("non-public destination");return addresses;
 }
 static boolean isPublic(InetAddress a){
  if(a.isAnyLocalAddress()||a.isLoopbackAddress()||a.isLinkLocalAddress()||a.isSiteLocalAddress()||a.isMulticastAddress())return false;
  byte[] b=a.getAddress();if(b.length==4){int x=b[0]&255,y=b[1]&255;
   return x!=0&&x!=10&&x!=127&&x<224&&x!=255&&!(x==100&&y>=64&&y<=127)&&!(x==169&&y==254)&&!(x==172&&y>=16&&y<=31)
    &&!(x==192&&(y==0||y==88||y==168))&&!(x==198&&(y==18||y==19||y==51))&&!(x==203&&y==0);
  }
  boolean mapped=true;for(int i=0;i<10;i++)mapped&=b[i]==0;mapped&=(b[10]&255)==255&&(b[11]&255)==255;
  if(mapped)try{return isPublic(InetAddress.getByAddress(Arrays.copyOfRange(b,12,16)));}catch(UnknownHostException ignored){return false;}
  int x=b[0]&255,y=b[1]&255,z=b[2]&255,w=b[3]&255;
  // Fail closed: only globally routed 2000::/3, excluding transition and documentation space.
  return (x&224)==32&&!(x==32&&y==1&&z<2) // IETF special-purpose /23, including Teredo and benchmarking
   &&!(x==32&&y==1&&z==13&&w==184) // documentation
   &&!(x==32&&y==2) // 6to4
   &&!(x==0&&y==100&&z==255&&w==155); // NAT64 well-known prefix
 }
 private static byte[] read(HttpEntity entity,int limit)throws IOException{if(entity==null)throw fail("AI_RESPONSE_INVALID");
  try(InputStream in=entity.getContent();ByteArrayOutputStream out=new ByteArrayOutputStream(Math.min(limit,8192))){byte[] buffer=new byte[8192];int n,total=0;while((n=in.read(buffer))!=-1){total+=n;if(total>limit)throw fail("AI_RESPONSE_TOO_LARGE");out.write(buffer,0,n);}return out.toByteArray();}}
 private static String withSlash(URI base){String path=base.getRawPath();return path==null||path.isEmpty()?"/":path.endsWith("/")?path:path+"/";}
 private static URI child(URI base,String suffix){return URI.create("https://"+base.getRawAuthority()+withSlash(base)+suffix);}
 private static boolean crlf(String value){return value.indexOf('\r')>=0||value.indexOf('\n')>=0;}
 private static Failure fail(String code){return new Failure(code);}
}
