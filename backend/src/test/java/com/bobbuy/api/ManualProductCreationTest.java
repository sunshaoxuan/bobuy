package com.bobbuy.api;

import com.bobbuy.model.*;
import com.bobbuy.repository.*;
import com.bobbuy.security.JwtTokenService;
import com.bobbuy.service.BobbuyStore;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"bobbuy.security.header-auth.enabled=false","bobbuy.product-basis.enabled=true","bobbuy.product-basis.merchants=1000"}) @AutoConfigureMockMvc
class ManualProductCreationTest {
 @Autowired MockMvc mvc; @Autowired ObjectMapper json; @Autowired BobbuyStore store;
 @Autowired ProductRepository products; @Autowired UserRepository users; @Autowired JwtTokenService tokens;
 @Autowired CategoryTreeNodeRepository nodes; @Autowired ProductPrimaryCategoryPathRepository paths;
 @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
 String auth,other,customer;
 @BeforeEach void setup(){
  store.seed();auth=tokens.createAccessToken(users.findById(1000L).orElseThrow());
  var foreign=new User(9098L,"manual-other",Role.AGENT,0);foreign.setUsername("manual_other");users.saveAndFlush(foreign);other=tokens.createAccessToken(foreign);
  customer=tokens.createAccessToken(users.findAll().stream().filter(u->u.getRoles().contains(Role.CUSTOMER)).findFirst().orElseThrow());
  nodes.saveAndFlush(new CategoryTreeNode("system-uncategorized",null,Map.of("ja-JP","未分類"),List.of("system-uncategorized"),Integer.MAX_VALUE,"UNCATEGORIZED"));
  nodes.saveAndFlush(new CategoryTreeNode("manual-root",null,Map.of("ja-JP","合成親分類"),List.of("manual-root"),0,null));
  nodes.saveAndFlush(new CategoryTreeNode("manual-leaf","manual-root",Map.of("ja-JP","合成子分類"),List.of("manual-root","manual-leaf"),0,null));
 }
 ObjectNode input(){var x=json.createObjectNode();x.put("requestId",UUID.randomUUID().toString());x.put("itemNumber","SYNTHETIC-"+UUID.randomUUID());x.putObject("name").put("ja-JP","合成手入力").put("zh-CN","合成手动录入").put("en-US","Synthetic manual item");x.putObject("description").put("ja-JP","日本語説明").put("zh-CN","中文说明").put("en-US","English description");x.putObject("specification").put("ja-JP","2個").put("zh-CN","2件").put("en-US","2 pieces");x.put("categoryNodeId","manual-leaf");x.putObject("attributes").put("netContent","1L").put("packSize","2");return x;}
 JsonNode create(ObjectNode x,String token) throws Exception{return json.readTree(mvc.perform(post("/api/mobile/products").header("Authorization","Bearer "+token).contentType(MediaType.APPLICATION_JSON).content(x.toString())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).path("data");}
 @Test void persistsPrivateMultilingualProductAndCurrentPathThenReadsAndEdits() throws Exception{
  var x=input();x.put("visibilityStatus","PUBLIC");x.put("merchantId",9098);x.put("basePrice",9999);
  var result=create(x,auth);String id=result.at("/product/id").asText();assertThat(id).isNotBlank();
  var p=products.findById(id).orElseThrow();assertThat(p.getMerchantId()).isEqualTo(1000);assertThat(p.getVisibilityStatus()).isEqualTo(ProductVisibility.DRAFTER_ONLY);assertThat(p.getSale()).isNull();assertThat(p.getBasePrice()).isZero();assertThat(p.getCategoryId()).isNull();assertThat(p.getCatalogData().categoryIds()).isEmpty();assertThat(p.getName()).containsEntry("en-US","Synthetic manual item");assertThat(p.getCatalogData().specification()).containsEntry("ja-JP","2個");assertThat(p.getAttributes()).containsEntry("netContent","1L");assertThat(paths.findById(id).orElseThrow().getCategoryNodeId()).isEqualTo("manual-leaf");
  mvc.perform(get("/api/mobile/products/"+id).header("Authorization","Bearer "+auth)).andExpect(status().isOk()).andExpect(jsonPath("$.data.product.description.en-US").value("English description"));
  mvc.perform(get("/api/mobile/products/"+id).header("Authorization","Bearer "+other)).andExpect(status().isNotFound());
  mvc.perform(patch("/api/mobile/products/"+id).header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON).content("{\"storageCondition\":\"CHILLED\"}")).andExpect(status().isOk());assertThat(products.findById(id).orElseThrow().getStorageCondition()).isEqualTo(StorageCondition.CHILLED);
 }
 @Test void enteredMediaSurvivesLaterCatalogEditWithoutAdmittingNewVideo() throws Exception{
  var x=input();var gallery=x.putArray("mediaGallery");
  gallery.addObject().put("url","https://example.invalid/synthetic.png").put("type","IMAGE").put("visible",false).putObject("title").put("ja-JP","合成画像");
  gallery.addObject().put("url","https://example.invalid/synthetic.mp4").put("type","VIDEO").putObject("title").put("ja-JP","合成動画");
  String id=create(x,auth).at("/product/id").asText();
  var profile=json.readTree(mvc.perform(get("/api/merchant/product-catalog/"+id).header("Authorization","Bearer "+auth)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).path("data").path("value");
  ((ObjectNode)profile).put("brand","Edited brand");var batch=json.createObjectNode().put("reviewed",true);batch.putArray("rows").add(profile);
  mvc.perform(put("/api/merchant/product-catalog").header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON).content(batch.toString())).andExpect(status().isOk());
  var saved=products.findById(id).orElseThrow();assertThat(saved.getBrand()).isEqualTo("Edited brand");assertThat(saved.getMediaGallery()).hasSize(2);assertThat(saved.getMediaGallery().get(0).isVisible()).isFalse();assertThat(saved.getMediaGallery().get(1).getType()).isEqualTo(com.bobbuy.model.MediaType.VIDEO);
  ((ObjectNode)profile).put("version",saved.getRecordVersion());((ObjectNode)profile.path("gallery").get(1)).put("url","https://example.invalid/different.mp4");
  mvc.perform(put("/api/merchant/product-catalog").header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON).content(batch.toString())).andExpect(status().isBadRequest());
 }
 @Test void minimalUnclassifiedDraftAndMandatoryNamePermissions() throws Exception{
  var x=input();x.remove(List.of("categoryNodeId","itemNumber","description","specification","attributes"));
  mvc.perform(post("/api/mobile/products").contentType(MediaType.APPLICATION_JSON).content(x.toString())).andExpect(status().isUnauthorized());
  mvc.perform(post("/api/mobile/products").header("Authorization","Bearer "+customer).contentType(MediaType.APPLICATION_JSON).content(x.toString())).andExpect(status().isForbidden());
  var bad=x.deepCopy();bad.set("name",json.createObjectNode().put("en-US","Only English"));mvc.perform(post("/api/mobile/products").header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON).content(bad.toString())).andExpect(status().isBadRequest());
  String id=create(x,auth).at("/product/id").asText();assertThat(paths.findById(id).orElseThrow().getCategoryNodeId()).isEqualTo("system-uncategorized");
 }
 @Test void categoryFailureRollsBackAndSameRequestCanRetry() throws Exception{
  var x=input();for(String category:List.of("家电数码","manual-root","rec-cat-retired")){
   x.put("categoryNodeId",category);mvc.perform(post("/api/mobile/products").header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON).content(x.toString())).andExpect(status().isBadRequest());
   assertThat(products.findAllByMerchantIdAndItemNumber(1000L,x.get("itemNumber").asText())).isEmpty();
  }
  x.put("categoryNodeId","manual-leaf");assertThat(create(x,auth).at("/product/id").asText()).isNotBlank();
 }
 @Test void concurrentRetryIsIdempotentAndDifferentRequestNeverOverwritesItem() throws Exception{
  var x=input();var executor=Executors.newFixedThreadPool(2);
  try{var futures=executor.invokeAll(List.<Callable<String>>of(()->create(x,auth).at("/product/id").asText(),()->create(x,auth).at("/product/id").asText()));String id=futures.get(0).get();assertThat(futures.get(1).get()).isEqualTo(id);
   var changed=x.deepCopy();changed.putObject("name").put("ja-JP","上書き禁止");assertThat(create(changed,auth).at("/product/name/ja-JP").asText()).isEqualTo("合成手入力");
   changed.put("requestId",UUID.randomUUID().toString());mvc.perform(post("/api/mobile/products").header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON).content(changed.toString())).andExpect(status().isBadRequest());
   assertThat(products.findAllByMerchantIdAndItemNumber(1000L,x.get("itemNumber").asText())).hasSize(1);
   assertThat(create(x,other).at("/product/id").asText()).isNotEqualTo(id);
   jdbc.update("update bb_product set deleted_at=current_timestamp where id=?",id);
   mvc.perform(post("/api/mobile/products").header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON).content(x.toString())).andExpect(status().isBadRequest());
  }finally{executor.shutdownNow();}
 }
 @Test void merchantBasis() throws Exception{
  var x=input();
  var basis=x.putObject("merchantBasis").put("mode","PER_100G").put("unit","100g").put("currency","JPY").put("referenceCost",398).put("revision",0);
  var row=create(x,auth);
  var id=row.at("/product/id").asText();
  assertThat(row.at("/merchantBasis/revision").asInt()).isOne();
  assertThat(row.path("product").has("merchantBasis")).isFalse();
  var url="/api/mobile/products/"+id;
  var edit=json.createObjectNode();edit.set("merchantBasis",basis.put("revision",1).put("referenceCost",420));
  mvc.perform(patch(url).header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON).content(edit.toString()))
   .andExpect(status().isOk()).andExpect(jsonPath("$.data.merchantBasis.revision").value(2));
  mvc.perform(patch(url).header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON).content(edit.toString())).andExpect(status().is4xxClientError());
  mvc.perform(patch(url).header("Authorization","Bearer "+other).contentType(MediaType.APPLICATION_JSON).content(edit.toString())).andExpect(status().is4xxClientError());
  var profile=(ObjectNode)json.readTree(mvc.perform(get("/api/merchant/product-catalog/"+id).header("Authorization","Bearer "+auth))
    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).at("/data/value");
  assertThat(profile.at("/merchantBasis/referenceCost").asInt()).isEqualTo(420);
  profile.set("merchantBasis",basis.put("revision",2).put("mode","PIECE").put("unit","box").put("currency","USD").put("referenceCost",3.25));
  var batch=json.createObjectNode().put("reviewed",true);batch.putArray("rows").add(profile);
  mvc.perform(put("/api/merchant/product-catalog").header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON).content(batch.toString())).andExpect(status().isOk());
  mvc.perform(get(url).header("Authorization","Bearer "+auth)).andExpect(status().isOk()).andExpect(jsonPath("$.data.merchantBasis.referenceCost").value(3.25));
  var product=products.findById(id).orElseThrow();
  assertThat(product.getSale()).isNull();assertThat(product.getBasePrice()).isZero();assertThat(product.getCurrency()).isEqualTo("JPY");
  assertThat(create(input(),auth).path("merchantBasis").isNull()).isTrue();
 }
 @Test void ordinaryEditsAfterPricingRevocation() throws Exception {
  String id=create(input(),other).at("/product/id").asText();
  var product=products.findById(id).orElseThrow();
  var history=new MerchantProductBasis(MerchantProductBasis.Mode.PIECE,"box",new java.math.BigDecimal("398.00"),"JPY",3);
  product.setMerchantBasis(history);
  products.saveAndFlush(product);
  String url="/api/mobile/products/"+id, catalog="/api/merchant/product-catalog", bearer="Bearer "+other;
  var edit=json.createObjectNode().put("storageCondition","CHILLED");
  var basis=edit.putObject("merchantBasis").put("mode","PIECE").put("unit","box")
    .put("currency","JPY").put("referenceCost",398).put("revision",3);
  mvc.perform(patch(url).header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON).content(edit.toString()))
    .andExpect(status().isOk()).andExpect(jsonPath("$.data.merchantBasis.revision").value(3));
  assertThat(products.findById(id).orElseThrow().getStorageCondition()).isEqualTo(StorageCondition.CHILLED);
  var profile=(ObjectNode)json.readTree(mvc.perform(get(catalog+"/"+id).header("Authorization",bearer))
    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).at("/data/value");
  profile.put("brand","Ordinary edit");
  var batch=json.createObjectNode().put("reviewed",true);batch.putArray("rows").add(profile);
  mvc.perform(put(catalog).header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON).content(batch.toString()))
    .andExpect(status().isOk());
  assertThat(products.findById(id).orElseThrow().getBrand()).isEqualTo("Ordinary edit");
  for(var denied:List.of(basis.deepCopy().put("revision",2),basis.deepCopy().putNull("referenceCost"),
                         basis.deepCopy().put("referenceCost",399))){
   edit.set("merchantBasis",denied);
   mvc.perform(patch(url).header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON).content(edit.toString()))
     .andExpect(status().isForbidden());
  }
  edit.putNull("merchantBasis");
  mvc.perform(patch(url).header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON).content(edit.toString()))
    .andExpect(status().isOk());
  var saved=products.findById(id).orElseThrow().getMerchantBasis();
  assertThat(saved.revision()).isEqualTo(3);
  assertThat(saved.referenceCost()).isEqualByComparingTo("398");
 }
 private String weightedProduct() throws Exception {
  var x=input();
  x.putObject("merchantBasis").put("mode","PER_100G").put("unit","100g").put("currency","JPY")
    .put("referenceCost",398).put("revision",0);
  return create(x,auth).at("/product/id").asText();
 }

 @Test void saleUnitRespectsBasis() throws Exception {
  String id=weightedProduct(),url="/api/merchant/product-pricing/"+id;
  var input=json.createObjectNode().put("revision",0).put("currency","JPY").put("amount",500)
    .put("unit","box").put("confirmed",true).put("reason","Synthetic unit check").put("enabled",true);
  mvc.perform(put(url+"/regular").header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON)
    .content(input.toString())).andExpect(status().isBadRequest());
  assertThat(products.findById(id).orElseThrow().getSale()).isNull();
  input.put("unit","100g");
  mvc.perform(put(url+"/regular").header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON)
    .content(input.toString())).andExpect(status().isOk());
  var response=mvc.perform(get(url).header("Authorization","Bearer "+auth)).andExpect(status().isOk()).andReturn();
  var history=json.readTree(response.getResponse().getContentAsByteArray()).at("/data/history");
  assertThat(history).hasSize(1);
  var doc=history.at("/0/value");
  input.remove("enabled");
  input.put("revision",1).put("unit","box").putObject("documents").put(doc.path("id").asText(),doc.path("version").asLong());
  mvc.perform(post(url+"/unit-correction").header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON)
    .content(input.toString())).andExpect(status().isBadRequest());
  var after=mvc.perform(get(url).header("Authorization","Bearer "+auth)).andExpect(status().isOk()).andReturn();
  assertThat(json.readTree(after.getResponse().getContentAsByteArray()).at("/data/history")).isEqualTo(history);
  assertThat(products.findById(id).orElseThrow().getSale().unit()).isEqualTo("100g");
 }

 @Test void translationKeepsBasis() throws Exception {
  String id=weightedProduct(),url="/api/merchant/product-catalog";
  var p=products.findById(id).orElseThrow();
  var d=p.getCatalogData();
  p.setCatalogData(new ProductCatalogData(d.specification(),d.model(),d.packaging(),d.categoryIds(),d.supplierId(),
    com.bobbuy.service.ProductCatalogService.sourceHash(p),1000L,java.time.Instant.now()));
  products.saveAndFlush(p);
  var response=mvc.perform(get(url+"/"+id).header("Authorization","Bearer "+auth)).andExpect(status().isOk()).andReturn();
  var value=json.readTree(response.getResponse().getContentAsByteArray()).at("/data/value");
  ((ObjectNode)value.path("name")).put("en-US","Updated synthetic translation");
  var batch=json.createObjectNode().put("translationsOnly",true);
  batch.putArray("rows").add(value);
  var changed=batch.deepCopy();
  ((ObjectNode)changed.at("/rows/0/merchantBasis")).put("referenceCost",399);
  mvc.perform(put(url).header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON)
    .content(changed.toString())).andExpect(status().isBadRequest());
  mvc.perform(post(url+"/preview").header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON)
    .content(batch.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.data[0].translationOnly").value(true));
  mvc.perform(put(url).header("Authorization","Bearer "+auth).contentType(MediaType.APPLICATION_JSON)
    .content(batch.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.data[0].value.merchantBasis.referenceCost").value(398));
  assertThat(products.findById(id).orElseThrow().getName().get("en-US")).isEqualTo("Updated synthetic translation");
 }
}
