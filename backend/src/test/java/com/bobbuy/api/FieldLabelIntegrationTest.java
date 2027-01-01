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

@SpringBootTest(properties="bobbuy.field-label.enabled=true")
@AutoConfigureMockMvc
class FieldLabelIntegrationTest {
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
        }
        docs.deleteAll();
        store.seed();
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
    @Test void noSaleRequiresBoundUnitAndVersion()throws Exception{
        regular();p.setSale(null);p=products.saveAndFlush(p);
        state("UNIT");
        capture.put("productId",p.getId()).put("productVersion",p.getRecordVersion()).put("expectedUnit","box");
        assertThat(submit().at("/current/amount").intValue()).isEqualTo(1280);
    }
}
