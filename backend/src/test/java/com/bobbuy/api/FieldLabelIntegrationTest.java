package com.bobbuy.api;

import com.bobbuy.model.*;
import com.bobbuy.repository.*;
import com.bobbuy.security.JwtTokenService;
import com.bobbuy.service.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"bobbuy.field-label.enabled=true","bobbuy.field-label.merchants=1000","bobbuy.product-basis.enabled=true","bobbuy.product-basis.merchants=1000"})
@AutoConfigureMockMvc
class FieldLabelIntegrationTest {
    @SpyBean FieldLabelPilot pilot;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired BobbuyStore store;
    @Autowired UserRepository users;
    @Autowired JwtTokenService tokens;
    @Autowired SupplierRepository suppliers;
    @Autowired ProductRepository products;
    @Autowired ProductPriceAdjustmentRepository docs;
    @Autowired ProductSaleService sales;
    @MockBean PricingTime time;
    @MockBean OfficialImageCandidateFinder finder;
    @Autowired CategoryTreeNodeRepository nodes;
    @SpyBean ProductPricingService pricing;
    @MockBean LlmGateway gateway;
    @SpyBean CostcoEvidencePersistence evidence;
    final Instant now=Instant.parse("2035-01-04T00:00:00Z");
    final Instant start=Instant.parse("2035-01-02T15:00:00Z");
    final Instant end=Instant.parse("2035-01-07T15:00:00Z");
    final String path="/api/product-photo-intake/labels/";
    String token,foreign;
    Product p;
    ObjectNode capture,facts;
    byte[] image;

    @BeforeEach void setup()throws Exception{
        db.execute("create table if not exists bb_costco_onboarding_evidence(merchant_id bigint,sha256 varchar(64),content bytea,primary key(merchant_id,sha256))");
        try(var connection=db.getDataSource().getConnection()){
            ScriptUtils.executeSqlScript(connection,new ClassPathResource("db/migration/V76__field_price_label.sql"));
            ScriptUtils.executeSqlScript(connection,new ClassPathResource("db/migration/V81__field_label_listing.sql"));
        }
        docs.deleteAll();
        store.seed();
        nodes.saveAndFlush(new CategoryTreeNode("system-uncategorized",null,Map.of("ja-JP","未分類"),
                List.of("system-uncategorized"),Integer.MAX_VALUE,"UNCATEGORIZED"));
        nodes.saveAndFlush(new CategoryTreeNode("label-leaf",null,Map.of("ja-JP","合成"),List.of("label-leaf"),0,null));
        when(time.now()).thenReturn(now);
        token=tokens.createAccessToken(users.findById(1000L).orElseThrow());
        var other=new User(9944L,"Synthetic owner",Role.AGENT,0);
        other.setUsername("label_other");
        foreign=tokens.createAccessToken(users.save(other));
        var supplier=new Supplier("label-test",Map.of("ja-JP","合成"),Map.of(),"");
        supplier.setMerchantId(1000L);
        suppliers.save(supplier);
        p=new Product();
        p.setMerchantId(1000L);
        p.setId("label-"+UUID.randomUUID());
        p.setItemNumber("00777-1");
        p.setName(Map.of("ja-JP","合成"));
        p.setCatalogData(new ProductCatalogData(Map.of("ja-JP","80x2"),null,"box",List.of(),"label-test",null,null,null));
        p.setAttributes(Map.of("sourceMarket","JP"));
        p.setVisibilityStatus(ProductVisibility.PUBLIC);
        p.setOrderMethod(OrderMethod.PRE_ORDER);
        sale(1280,"box");
        capture=json.createObjectNode().put("market","JP").put("supplierId","label-test")
                .put("observedAt",now.toString()).put("expectedItem","00777-1");
        facts=json.createObjectNode().put("itemNumber","00777-1").put("packaging","box").put("specification","80x2")
                .put("unit","box").put("basis","EACH").put("currency","JPY").put("tax","INCLUDED")
                .put("scope","ALL").put("conditions","NONE").put("kind","PROMOTION").put("regular",1280)
                .put("reduction",300).put("from","2035-01-03").put("through","2035-01-07");
        var out=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(20,20,1),"png",out);
        image=out.toByteArray();
        // H2 lacks PostgreSQL ON CONFLICT (merchant_id, sha256). Keep the actual verified read.
        doAnswer(call->{
            String hash=CostcoEvidencePersistence.hash(image);
            db.update("merge into bb_costco_onboarding_evidence(merchant_id,sha256,content) key(merchant_id,sha256) values(?,?,?)",
                    1000L,hash,image);
            return hash;
        }).when(evidence).putPrivatePhoto(eq(1000L),any());
        when(gateway.generatePinned(eq(CostcoEvidenceAcquisitionPlanner.REQUIRED_NODE),anyString(),anyList()))
                .thenAnswer(call->new LlmGateway.PinnedCompletion(facts.toString(),"mock","synthetic",null,1,null,null));
    }
    void sale(int amount,String unit){
        p.setSale(new ProductSale(BigDecimal.valueOf(amount),"JPY",unit,null,null,1,1000L,start.minusSeconds(10),true));
        p=products.saveAndFlush(p);
    }
    @AfterEach void cleanup(){docs.deleteAll();products.deleteById(p.getId());}
    JsonNode submit(UUID op)throws Exception{
        var response=mvc.perform(multipart(path+op)
                .file(new MockMultipartFile("file","synthetic.png","image/png",image))
                .file(new MockMultipartFile("capture","","application/json",json.writeValueAsBytes(capture)))
                .header("Authorization","Bearer "+token)).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).at("/data/result");
    }
    JsonNode submit()throws Exception{return submit(UUID.randomUUID());}
    void state(String expected)throws Exception{assertThat(submit().path("state").asText()).isEqualTo(expected);}
    void regular(){facts.put("kind","REGULAR").remove(List.of("reduction","from","through"));}
    ProductPriceAdjustment draft(){
        var d=new ProductPriceAdjustment();
        d.merchantId=d.createdBy=d.updatedBy=1000L;
        d.createdAt=d.updatedAt=start;
        d.type=ProductPriceAdjustment.Type.PROMOTION;
        d.currency="JPY";d.startsAt=start;d.endsAt=end;d.sourceNote="Synthetic";
        var l=new ProductPriceAdjustmentLine();
        l.document=d;l.productId=p.getId();l.unit="box";
        l.amount=BigDecimal.valueOf(980);l.beforeAmount=BigDecimal.valueOf(1280);
        d.lines.add(l);
        return docs.saveAndFlush(d);
    }

    @Test void pilotRevokedKeepsReceiptAndRejectsAllWrites()throws Exception{
        UUID op=UUID.randomUUID();
        var original=submit(op);
        assertThat(original.path("state").asText()).isEqualTo("READY");
        assertThat(pilot.allowed(9944L)).isFalse();
        doReturn(false).when(pilot).allowed(1000L);
        for(String auth:List.of(token,foreign)){
            mvc.perform(multipart(path+op)
                    .file(new MockMultipartFile("file","synthetic.png","image/png",image))
                    .file(new MockMultipartFile("capture","","application/json",json.writeValueAsBytes(capture)))
                    .header("Authorization","Bearer "+auth)).andExpect(status().isForbidden());
        }
        mvc.perform(post(path+op+"/retry").header("Authorization","Bearer "+token)).andExpect(status().isForbidden());
        mvc.perform(post(path+op+"/listing").header("Authorization","Bearer "+token)
                .contentType("application/json").content("{}")).andExpect(status().isForbidden());
        front(op,1,image,token).andExpect(status().isForbidden());
        var result=mvc.perform(get(path+op).header("Authorization","Bearer "+token))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(json.readTree(result.getContentAsByteArray()).at("/data/result")).isEqualTo(original);
        verify(gateway,times(1)).generatePinned(any(),anyString(),anyList());
    }

    @Test void activeReductionReplayOwnershipAndTokyoExpiry()throws Exception{
        UUID op=UUID.randomUUID();
        var r=submit(op);
        assertThat(r.at("/current/amount").intValue()).isEqualTo(980);
        assertThat(r.at("/current/priceChange/endsAt").asText()).isEqualTo(end.toString());
        assertThat(submit(op)).isEqualTo(r);
        verify(gateway,times(1)).generatePinned(any(),anyString(),anyList());
        mvc.perform(get(path+op).header("Authorization","Bearer "+foreign)).andExpect(status().isNotFound());
        mvc.perform(get(path+op)).andExpect(status().is4xxClientError());
        assertThat(sales.quoteAt(p,end.minusMillis(1)).orElseThrow().amount()).isEqualByComparingTo("980");
        assertThat(sales.quoteAt(p,end).orElseThrow().amount()).isEqualByComparingTo("1280");
        facts.put("through","2035-01-08");state("OVERLAP");
        assertThat(docs.count()).isOne();
    }
    @Test void futureAndSuccessor()throws Exception{
        facts.put("from","2035-01-08").put("through","2035-01-09").put("reduction",200);
        var r=submit();
        assertThat(r.at("/current/amount").intValue()).isEqualTo(1280);
        assertThat(r.at("/promotion/amount").intValue()).isEqualTo(1080);
        facts.put("from","2035-01-03").put("through","2035-01-07").put("reduction",300);
        state("READY");
        assertThat(sales.quoteAt(p,end).orElseThrow().amount()).isEqualByComparingTo("1080");
    }
    @Test void concurrentRetakesAndDraft()throws Exception{
        var draft=draft();
        var pool=Executors.newFixedThreadPool(2);
        try{
            var a=pool.submit(()->submit());
            var b=pool.submit(()->submit());
            for(var r:List.of(a.get(),b.get()))assertThat(r.path("documentId").longValue()).isEqualTo(draft.id);
            assertThat(docs.count()).isOne();
            assertThat(docs.findById(draft.id).orElseThrow().status).isEqualTo(ProductPriceAdjustment.Status.APPROVED);
        }finally{pool.shutdownNow();}
    }
    @Test void concurrentCreation()throws Exception{
        var pool=Executors.newFixedThreadPool(2);
        try{
            var a=pool.submit(()->submit());
            var b=pool.submit(()->submit());
            var result=a.get();
            assertThat(result.path("state").asText()).isEqualTo("READY");
            assertThat(b.get().path("documentId")).isEqualTo(result.path("documentId"));
            assertThat(docs.count()).isOne();
        }finally{pool.shutdownNow();}
    }
    @Test void lateEditAndRetry()throws Exception{
        var op=UUID.randomUUID();
        capture.put("observedAt",now.minusSeconds(10).toString());
        p.setSale(new ProductSale(BigDecimal.valueOf(1440),"JPY","box",null,null,2,1000L,now,true));
        p=products.saveAndFlush(p);
        assertThat(submit(op).path("state").asText()).isEqualTo("LATE");
        mvc.perform(post(path+op+"/retry").header("Authorization","Bearer "+token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.result.state").value("LATE"));
        verify(gateway,times(1)).generatePinned(any(),anyString(),anyList());
        assertThat(docs.count()).isZero();
    }
    @Test void listAlreadyShowsOfferButNoDocument()throws Exception{
        sale(980,"box");
        state("READY");
        assertThat(docs.count()).isEqualTo(2);
        assertThat(sales.quoteAt(products.findById(p.getId()).orElseThrow(),end).orElseThrow().amount()).isEqualByComparingTo("1280");
    }
    @Test void rejectsIncompleteWrongAndLate()throws Exception{
        facts.put("itemNumber","00777");state("ITEM");
        capture.remove("expectedItem");state("NEEDS_LISTING");
        facts.put("itemNumber","00777-1").put("unit","100g");state("UNIT");
        facts.put("unit","box").put("specification","80x3");state("PRODUCT_OR_VERSION");
        facts.put("specification","80x2").put("conditions","limit 1");state("CONDITIONS");
        facts.put("conditions","NONE").remove("through");state("DATES");
        facts.put("through","2035-01-07").put("offer",970);state("REDUCTION");
        facts.put("offer",980);capture.put("observedAt",start.minusSeconds(60).toString());state("LATE");
        assertThat(docs.count()).isZero();
    }
    @Test void weightOnlyComparesUnitAndRegularChangesOnce()throws Exception{
        sale(398,"100g");regular();
        facts.put("unit","100g").put("basis","PER_100G").put("regular",398).put("netGrams",1500).put("packageTotal",5970);
        state("READY");
        facts.put("netGrams",1200).put("packageTotal",4776);state("READY");
        facts.remove("netGrams");state("PACKAGE");
        assertThat(docs.count()).isZero();
        facts.remove("packageTotal");facts.put("regular",399);
        assertThat(submit().at("/current/amount").intValue()).isEqualTo(399);
        assertThat(docs.count()).isOne();
    }
    @Test void masterBlocksWrongBasisWithoutSale()throws Exception{
        regular();p.setSale(null);
        p.setMerchantBasis(new MerchantProductBasis(MerchantProductBasis.Mode.PER_100G,"100g",BigDecimal.valueOf(398),"JPY",1));
        p=products.saveAndFlush(p);
        capture.put("productId",p.getId()).put("productVersion",p.getRecordVersion()).put("expectedUnit","box");
        state("UNIT");
        assertThat(products.findById(p.getId()).orElseThrow().getSale()).isNull();
        assertThat(docs.count()).isZero();
    }
    @Test void noSaleRequiresBoundUnitAndVersion()throws Exception{
        regular();p.setSale(null);p=products.saveAndFlush(p);
        state("UNIT");
        capture.put("productId",p.getId()).put("productVersion",p.getRecordVersion()).put("expectedUnit","box");
        assertThat(submit().at("/current/amount").intValue()).isEqualTo(1280);
    }

    ObjectNode newItem(String item){
        facts.put("itemNumber",item);
        capture.put("expectedItem",item);
        var d=facts.putObject("listing").put("itemNumber",item).put("packaging","box").put("unit","box")
                .put("categoryNodeId","label-leaf").put("storageCondition","AMBIENT");
        for(var key:List.of("names","descriptions","specifications")){
            var map=d.putObject(key);
            for(var lang:List.of("ja-JP","zh-CN","zh-TW","en-US"))map.put(lang,key.equals("specifications")?"80x2":"Synthetic "+lang);
        }
        return d;
    }
    JsonNode read(UUID op)throws Exception{
        var r=mvc.perform(get(path+op).header("Authorization","Bearer "+token)).andExpect(status().isOk()).andReturn();
        return json.readTree(r.getResponse().getContentAsByteArray()).path("data");
    }
    JsonNode imageState(UUID op,String state)throws Exception{
        for(int i=0;i<100;i++){
            var listing=read(op).path("listing");
            if(state.equals(listing.path("imageState").asText()))return listing;
            Thread.sleep(25);
        }
        throw new AssertionError(read(op).toString());
    }
    @Test void listingConcurrentPrivatePromotionAndFailedLookup()throws Exception{
        newItem("00801-1");
        when(finder.find(any())).thenThrow(new IllegalStateException("offline"));
        var op=UUID.randomUUID();
        var pool=Executors.newFixedThreadPool(2);
        try{
            var a=pool.submit(()->submit(op));
            var b=pool.submit(()->submit());
            var result=a.get();
            assertThat(result.path("state").asText()).as(result.toString()).isEqualTo("READY");
            assertThat(b.get().path("productId")).isEqualTo(result.path("productId"));
            assertThat(result.at("/current/amount").intValue()).isEqualTo(980);
            assertThat(submit(op)).isEqualTo(result);
            imageState(op,"UNAVAILABLE");
            var rows=products.findAllByMerchantIdAndItemNumber(1000L,"00801-1");
            assertThat(rows).hasSize(1);
            var product=rows.get(0);
            assertThat(product.getMerchantBasis().mode()).isEqualTo(MerchantProductBasis.Mode.PIECE);
            assertThat(product.getMerchantBasis().referenceCost()).isNull();
            assertThat(product.getVisibilityStatus()).isEqualTo(ProductVisibility.DRAFTER_ONLY);
            assertThat(product.getMediaGallery()).isEmpty();
            assertThat(product.getCatalogData().categoryIds()).containsExactly("label-leaf");
            assertThat(sales.quoteAt(product,now)).isEmpty();
            assertThat(sales.effectiveAt(product,end).orElseThrow().amount()).isEqualByComparingTo("1280");
            assertThat(docs.count()).isEqualTo(2);
        }finally{pool.shutdownNow();}
    }
    @Test void listingRetainsIdentityAfterPricingRollback()throws Exception{
        newItem("00802");regular();
        var op=UUID.randomUUID();
        doThrow(new IllegalStateException("synthetic")).doCallRealMethod().when(pricing).regular(anyString(),any());
        assertThat(submit(op).path("state").asText()).isEqualTo("READBACK");
        var id=read(op).at("/listing/productId").asText();
        assertThat(products.findById(id).orElseThrow().getSale()).isNull();
        mvc.perform(post(path+op+"/retry").header("Authorization","Bearer "+token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.result.productId").value(id))
                .andExpect(jsonPath("$.data.result.current.amount").value(1280));
        assertThat(products.findAllByMerchantIdAndItemNumber(1000L,"00802")).hasSize(1);
        verify(gateway,times(1)).generatePinned(any(),anyString(),anyList());
    }
    @Test void listingRequiresCompleteIdentityAndAllowsOriginalOperationSupplement()throws Exception{
        var d=newItem("00803");
        var original=d.deepCopy();
        d.put("categoryNodeId","missing");state("NEEDS_LISTING");
        d.put("categoryNodeId","label-leaf").put("packaging","bag");state("NEEDS_LISTING");
        d.put("packaging","box").withObject("/specifications").put("ja-JP","80x4");state("NEEDS_LISTING");
        d.withObject("/specifications").put("ja-JP","80x2");
        d.withObject("/names").remove("zh-TW");
        var op=UUID.randomUUID();
        assertThat(submit(op).path("state").asText()).isEqualTo("NEEDS_LISTING");
        assertThat(products.findAllByMerchantIdAndItemNumber(1000L,"00803")).isEmpty();
        for(String auth:List.of(foreign,token,token)){
            var response=mvc.perform(post(path+op+"/listing").header("Authorization","Bearer "+auth)
                    .contentType("application/json").content(json.writeValueAsBytes(original)));
            if(auth.equals(foreign))response.andExpect(status().isNotFound());
            else response.andExpect(status().isOk()).andExpect(jsonPath("$.data.result.state").value("READY"));
        }
        assertThat(products.findAllByMerchantIdAndItemNumber(1000L,"00803")).hasSize(1);
    }
    @Test void listingNoAmbiguousExistingOrVariantOverwrite()throws Exception{
        newItem("00777-1");facts.put("specification","other");
        state("PRODUCT_OR_VERSION");
        var copy=new Product();
        copy.setId("duplicate-"+UUID.randomUUID());copy.setMerchantId(1000L);copy.setItemNumber("00777-1");
        copy.setAttributes(p.getAttributes());copy.setCatalogData(p.getCatalogData());copy.setName(p.getName());
        products.saveAndFlush(copy);
        try{
            facts.put("specification","80x2");state("photo.conflict");
            assertThat(docs.count()).isZero();
            assertThat(products.findAllByMerchantIdAndItemNumber(1000L,"00777-1")).hasSize(2);
        }finally{products.deleteById(copy.getId());}
    }
    @Test void listingOldProductOfficialCandidateOnlyAndExistingProtected()throws Exception{
        when(finder.find(any())).thenReturn(Optional.of(new OfficialImageCandidateFinder.Candidate(
                "https://example.invalid/item","https://example.invalid/front","synthetic")));
        var op=UUID.randomUUID();submit(op);
        assertThat(imageState(op,"CANDIDATE").at("/candidate/matchBasis").asText()).isEqualTo("synthetic");
        p=products.findById(p.getId()).orElseThrow();
        assertThat(p.getMediaGallery()).isEmpty();
        p.setMediaGallery(List.of(new MediaGalleryItem("https://example.invalid/existing",MediaType.IMAGE,Map.of())));
        p=products.saveAndFlush(p);
        var second=UUID.randomUUID();submit(second);imageState(second,"EXISTING");
        verify(finder,times(1)).find(any());
        assertThat(products.findById(p.getId()).orElseThrow().getMediaGallery().get(0).getUrl()).endsWith("/existing");
    }
    org.springframework.test.web.servlet.ResultActions front(UUID op,long version,byte[] bytes,String auth)throws Exception{
        return mvc.perform(multipart(path+op+"/front").file(new MockMultipartFile("file","front.png","image/png",bytes))
                .param("confirmedSafeFront","true").param("productVersion",String.valueOf(version))
                .header("Authorization","Bearer "+auth));
    }
    @Test void listingIndependentFrontOnly()throws Exception{
        newItem("00804");regular();
        var op=UUID.randomUUID();
        var result=submit(op);
        var id=result.path("productId").asText();
        long version=result.path("productVersion").asLong();
        var out=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(27,27,1),"png",out);
        byte[] front=out.toByteArray();
        front(op,version,front,foreign).andExpect(status().isNotFound());
        front(op,version,image,token).andExpect(status().isBadRequest());
        verify(gateway,times(1)).generatePinned(any(),anyString(),anyList());
        for(String answer:List.of("PRICE","RECEIPT","PERSONAL_DATA","UNKNOWN","SAFE_FRONT")){
            doReturn(new LlmGateway.PinnedCompletion(answer,"mock","synthetic",null,1,null,null))
                    .when(gateway).generatePinned(any(),anyString(),anyList());
            if(answer.equals("SAFE_FRONT"))front(op,version,front,token).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.listing.imageState").value("FRONT"));
            else front(op,version,front,token).andExpect(status().isBadRequest());
        }
        front(op,version,front,token).andExpect(status().is4xxClientError());
        var entries=products.findById(id).orElseThrow().getMediaGallery();
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).getSha256()).isEqualTo(CostcoEvidencePersistence.hash(front));
    }
}
