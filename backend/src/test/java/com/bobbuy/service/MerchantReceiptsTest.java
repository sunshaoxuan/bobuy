package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import com.bobbuy.api.MobileReceiptController;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.service.MerchantReceipts.*;
import com.bobbuy.service.MerchantReceipts.Conflict;
import com.bobbuy.repository.TripRepository;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.repository.ProductRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.jdbc.Sql;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:d2_receipt;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V77__merchant_purchase.sql", "/db/migration/V82__merchant_receipts.sql"})
class MerchantReceiptsTest {
    @Autowired MerchantReceipts receipts;
    @Autowired MerchantPurchases purchases;
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired TripRepository trips;
    @MockBean MerchantPurchases.Admission purchaseGate;
    @MockBean MerchantReceipts.Admission gate;
    @MockBean ProcurementReceiptRecognitionService ocr;
    private Long trip;
    private Item box;
    private String code;
    private static final Instant TIME = Instant.parse("2027-01-01T03:00:00Z");
    private static UUID key() { return UUID.randomUUID(); }
    private static BigDecimal yen(int value) { return BigDecimal.valueOf(value); }

    private void login(long id) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Long.toString(id),null,List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    @BeforeEach void seed() {
        store.seed();
        trip = store.createTrip(new Trip(null,1000L,"D2",LocalDate.now().plusDays(2),TripStatus.PUBLISHED,null)).getId();
        Product product = products.findByMerchantId(1000L).get(0);
        code = "D2" + trip;
        product.setItemNumber(code);
        product.setCurrency("JPY");
        product.setCatalogData(new ProductCatalogData(Map.of("ja-JP","large"),null,"box",List.of(),null,null,null,null));
        product.setSale(new ProductSale(yen(980),"JPY","box",null,null,1L,1000L,Instant.now(),true));
        products.saveAndFlush(product);
        box = new Item(product.getId(),"large","box","JPY",Mode.PIECE);
        login(1000);
        when(gate.allowed(eq(1000L),any())).thenReturn(true);
        when(purchaseGate.allowed(eq(1000L),any())).thenReturn(true);
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private Upload image(Long source, String number, int paid) {
        return new Upload(new Ticket(source,number,"Store",TIME,"JPY",yen(paid)),"photo.jpg",
                Base64.getEncoder().encodeToString(key().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private UUID upload(Long source, int paid) {
        return receipts.upload(key(),image(source,key().toString(),paid)).receiptId();
    }

    private List<Stock> buy(Long source, int count) {
        return purchases.batchUnits(purchases.buy(key(),new Purchase(source,TIME,List.of(
                new PurchaseLine(box,Collections.nCopies(count,new Piece(yen(400),null)))))).batchId());
    }

    private Share part(Stock stock, int net, int discount) {
        return new Share(stock.purchaseLineId(),stock.unit(),yen(net),yen(discount));
    }

    private Line line(Stock stock) {
        return new Line(key(),"box",stock.item(),1,stock.piece().grams(),yen(400),yen(0),false,List.of(part(stock,400,0)));
    }

    private Review review(UUID id, Line... rows) { return new Review(id,0,List.of(rows),Set.of()); }

    @Autowired MobileReceiptController mobile;
    @Autowired ObjectMapper json;

    @Test void mobileConflictCodes() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(mobile).build();
        var path = "/api/merchant/trips/"+trip+"/receipts/confirm";
        var a = buy(trip,1).get(0);
        String number = key().toString();
        var id = receipts.upload(key(),image(trip,number,400)).receiptId();
        var stale = new Share(a.purchaseLineId(),new Selection(a.unit().stockUnitId(),2),yen(400),yen(0));
        var old = new Line(key(),"box",box,1,null,yen(400),yen(0),false,List.of(stale));
        mvc.perform(post(path).header("X-Operation-Id",key()).contentType("application/json")
                .content(json.writeValueAsBytes(review(id,old)))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("PURCHASE_STALE"));
        receipts.upload(key(),image(trip,number,400));
        mvc.perform(post(path).header("X-Operation-Id",key()).contentType("application/json")
                .content(json.writeValueAsBytes(review(id,line(a))))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("RECEIPT_DUPLICATE_REVIEW"));
        assertThat(receipts.detail(id).review().revision()).isZero();
    }

    @Test void mobileHttp() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(mobile).build();
        var root = "/api/merchant/trips/"+trip+"/receipts";
        var op = key();
        var input = image(trip,"A",400);
        var stock = buy(trip,1).get(0);
        mvc.perform(post(root+"/upload").header("X-Operation-Id",op).contentType("application/json")
                .content(json.writeValueAsBytes(input))).andExpect(status().isBadRequest());
        var body = json.writeValueAsBytes(new Upload(input.ticket(),"shop.jpg","data:image/jpeg;base64,/9j/AA=="));
        mvc.perform(post(root+"/upload").header("X-Operation-Id",op).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.reused").value(false));
        UUID id = receipts.uploadResult(op).receiptId();
        mvc.perform(post(root+"/upload").header("X-Operation-Id",key()).contentType("application/json").content(body))
                .andExpect(jsonPath("$.data.reused").value(true));
        when(ocr.recognize(anyString(),anyString(),anyList())).thenReturn(Map.of("receiptItems",List.of(Map.of("name","box"))));
        mvc.perform(post(root+"/recognize").header("X-Operation-Id",key()).contentType("application/json")
                .content(json.writeValueAsBytes(id))).andExpect(status().isOk());
        mvc.perform(get(root+"/"+id)).andExpect(jsonPath("$.data.scans[0].items[0].name").value("box"));
        var confirm = key();
        mvc.perform(post(root+"/confirm").header("X-Operation-Id",confirm).contentType("application/json")
                .content(json.writeValueAsBytes(review(id,line(stock))))).andExpect(jsonPath("$.data.reconciled").value(true));
        mvc.perform(get(root)).andExpect(jsonPath("$.data.units[0].receiptId").value(id.toString()));
        Long other = store.createTrip(new Trip(null,1000L,"D2",LocalDate.now().plusDays(3),TripStatus.PUBLISHED,null)).getId();
        mvc.perform(get("/api/merchant/trips/"+other+"/receipts/"+id)).andExpect(status().isNotFound());
        when(gate.allowed(1000L,trip)).thenReturn(false);
        mvc.perform(get(root)).andExpect(status().isForbidden());
        mvc.perform(get(root+"/operations/confirm/"+confirm)).andExpect(jsonPath("$.data.revision").value(1));
        login(2000);
        assertThatThrownBy(() -> mobile.enabled(trip)).isInstanceOf(ApiException.class);
    }

    @Test void splitPrivateAndPendingDoNotBlockVerifiedShares() {
        var batch = buy(trip,2);
        Stock a = batch.get(0), b = batch.get(1), c = buy(trip,1).get(0);
        UUID id = upload(trip,1020);
        var row = new Line(key(),"two",box,2,null,yen(800),yen(100),false,List.of(part(a,350,50)));
        var personal = new Line(key(),"private",null,1,null,yen(300),yen(0),true,List.of());
        assertThat(receipts.suggest(id,code,row,List.of(a.batchId(),c.batchId()))).containsExactly(b,c);
        assertThat(receipts.suggest(id,"wrong",row,List.of(a.batchId()))).isEmpty();
        var operation = key();
        var input = review(id,row,personal);
        Result pending = receipts.confirm(operation,input);
        assertThat(pending.reconciled()).isFalse();
        assertThat(pending.totalDifference()).isEqualByComparingTo("20");
        assertThat(pending.differences()).containsExactly(new Difference(row.lineId(),1,yen(350),yen(50)));
        assertThat(receipts.confirm(operation,input)).isEqualTo(pending);
        assertThat(receipts.reviewResult(operation)).isEqualTo(pending);
        assertThat(receipts.verified(a.unit().stockUnitId()).orElseThrow().net()).isEqualByComparingTo("350");
        assertThat(receipts.verified(c.unit().stockUnitId())).isEmpty();
        assertThatThrownBy(() -> receipts.confirm(key(),input)).hasMessage("RECEIPT_STALE");
        assertThatThrownBy(() -> receipts.confirm(key(),new Review(id,1,List.of(personal),Set.of())))
                .hasMessage("RECEIPT_CONFIRMED");
        var complete = new Line(row.lineId(),"two",box,2,null,yen(800),yen(100),false,
                List.of(part(a,350,50),part(c,350,50)));
        var extra = new Line(key(),"bag",null,1,null,yen(20),yen(0),true,List.of());
        assertThat(receipts.confirm(key(),new Review(id,1,List.of(complete,personal,extra),Set.of())).reconciled()).isTrue();
        assertThat(receipts.detail(id).status().reconciled()).isTrue();
        assertThat(receipts.confirm(key(),review(upload(trip,400),line(b))).reconciled()).isTrue();
        assertThat(purchases.batchUnits(a.batchId())).isEqualTo(batch);
        assertThat(receipts.verified(c.unit().stockUnitId()).orElseThrow().purchaseLineId()).isEqualTo(c.purchaseLineId());
    }

    @Test void completeAcrossDecimalScales() {
        var boxes = buy(trip,2);
        var a = boxes.get(0);
        var b = boxes.get(1);
        var weighted = new Item(box.productId(),"large","box","JPY",Mode.PER_100G);
        var batch = purchases.buy(key(),new Purchase(trip,TIME,List.of(
                new PurchaseLine(weighted,List.of(new Piece(null,yen(318)))))));
        var pack = purchases.batchUnits(batch.batchId()).get(0);
        UUID id = upload(trip,1100);
        var original = new Share(a.purchaseLineId(),a.unit(),new BigDecimal("350.00"),new BigDecimal("50.00"));
        var partial = new Line(key(),"two",box,2,null,yen(800),yen(100),false,List.of(original));
        var weighed = new Line(key(),"pack",weighted,1,new BigDecimal("318.0000"),yen(400),yen(0),false,
                List.of(part(pack,400,0)));
        receipts.confirm(key(),review(id,partial,weighed));

        var repriced = new Line(partial.lineId(),"two",box,2,null,yen(800),yen(100),false,
                List.of(part(a,351,49),part(b,349,51)));
        assertThatThrownBy(() -> receipts.confirm(key(),new Review(id,1,List.of(repriced,weighed),Set.of())))
                .hasMessage("RECEIPT_CONFIRMED");
        var changed = new Line(weighed.lineId(),"pack",weighted,1,yen(319),yen(400),yen(0),false,weighed.shares());
        assertThatThrownBy(() -> receipts.confirm(key(),new Review(id,1,List.of(partial,changed),Set.of())))
                .hasMessage("RECEIPT_CONFIRMED");

        var complete = new Line(partial.lineId(),"two",box,2,null,yen(800),yen(100),false,
                List.of(part(b,350,50),part(a,350,50)));
        var same = new Line(weighed.lineId(),"pack",weighted,1,yen(318),yen(400),yen(0),false,weighed.shares());
        assertThat(receipts.confirm(key(),new Review(id,1,List.of(complete,same),Set.of())).reconciled()).isTrue();
        assertThat(receipts.verified(a.unit().stockUnitId()).orElseThrow().revision()).isOne();
        assertThat(receipts.verified(pack.packageId()).orElseThrow().revision()).isOne();
        assertThat(receipts.verified(b.unit().stockUnitId()).orElseThrow().revision()).isEqualTo(2);
    }

    @Test void imageReuseTicketWarningAndLateRecognition() {
        var input = image(trip,key().toString(),400);
        UUID op = key();
        var saved = receipts.upload(op,input);
        UUID id = saved.receiptId();
        assertThat(receipts.uploadResult(op)).isEqualTo(saved);
        var repeat = receipts.upload(key(),new Upload(input.ticket(),"renamed","data:image/jpeg;base64,"+input.imageBase64()));
        assertThat(repeat.reused()).isTrue();
        assertThat(repeat.receiptId()).isEqualTo(id);
        var second = receipts.upload(key(),image(trip,input.ticket().number(),400));
        assertThat(second.possibleDuplicates()).containsExactly(id);
        var stock = buy(trip,1).get(0);
        var row = line(stock);
        assertThatThrownBy(() -> receipts.confirm(key(),review(id,row))).hasMessage("RECEIPT_DUPLICATE_REVIEW");
        when(ocr.recognize(anyString(),anyString(),anyList()))
                .thenReturn(Map.of("amount",400)).thenReturn(Map.of("amount",900));
        UUID scan = key();
        var original = receipts.recognize(scan,id);
        assertThat(receipts.recognize(scan,id)).isEqualTo(original);
        receipts.confirm(key(),new Review(id,0,List.of(row),Set.of(second.receiptId())));
        assertThat(receipts.recognize(key(),id).baseRevision()).isEqualTo(1);
        assertThat(receipts.candidates(id)).extracting(c -> c.raw().get("amount").asInt()).containsExactlyInAnyOrder(400,900);
        assertThat(receipts.detail(id).review().lines()).containsExactly(row);
        assertThat(receipts.verified(stock.unit().stockUnitId()).orElseThrow().net()).isEqualByComparingTo("400");
        login(2000);
        assertThatThrownBy(() -> receipts.detail(id)).isInstanceOf(Conflict.class);
        assertThat(receipts.verified(stock.unit().stockUnitId())).isEmpty();
        assertThatThrownBy(() -> receipts.uploadResult(op)).isInstanceOf(ApiException.class);
    }

    @Test void rejectInvalidSharesAndFrozenWrites() {
        var a = buy(trip,1).get(0);
        var id = upload(trip,400);
        var wrongTrip = upload(null,400);
        assertThatThrownBy(() -> receipts.confirm(key(),review(wrongTrip,line(a)))).hasMessage("RECEIPT_BASIS");
        assertThatThrownBy(() -> receipts.confirm(key(),review(id,line(a),line(a)))).hasMessage("RECEIPT_DUPLICATE_UNIT");
        var bad = new Line(key(),"bad",box,1,null,yen(400),yen(50),false,List.of(part(a,400,0)));
        assertThatThrownBy(() -> receipts.confirm(key(),review(id,bad))).hasMessage("RECEIPT_BALANCE");
        var stale = new Share(a.purchaseLineId(),new Selection(a.unit().stockUnitId(),2),yen(400),yen(0));
        var old = new Line(key(),"old",box,1,null,yen(400),yen(0),false,List.of(stale));
        assertThatThrownBy(() -> receipts.confirm(key(),review(id,old))).hasMessageStartingWith("PURCHASE_STALE");
        assertThat(receipts.detail(id).review().revision()).isZero();
        var frozen = trips.findById(trip).orElseThrow();
        frozen.setStatus(TripStatus.COMPLETED);
        trips.saveAndFlush(frozen);
        assertThatThrownBy(() -> receipts.confirm(key(),review(id,line(a)))).hasMessage("RECEIPT_TRIP");
        when(gate.allowed(1000L,null)).thenReturn(false);
        assertThatThrownBy(() -> receipts.confirm(key(),review(wrongTrip))).hasMessage("RECEIPT_DISABLED");
        assertThat(receipts.detail(wrongTrip).status().reconciled()).isFalse();
    }

    @Test void weightedPackageAndConcurrentReceiptsWithoutTrip() throws Exception {
        var weighted = new Item(box.productId(),"large","box","JPY",Mode.PER_100G);
        var batch = purchases.buy(key(),new Purchase(null,TIME,List.of(
                new PurchaseLine(weighted,List.of(new Piece(null,yen(318)),new Piece(null,yen(407)))))));
        var stock = purchases.batchUnits(batch.batchId()).get(0);
        UUID one = upload(null,400), two = upload(null,400);
        var wrong = new Line(key(),"package",weighted,1,yen(407),yen(400),yen(0),false,List.of(part(stock,400,0)));
        assertThatThrownBy(() -> receipts.confirm(key(),review(one,wrong))).hasMessage("RECEIPT_BASIS");
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var jobs = List.of(one,two).stream().map(id -> pool.submit(() -> {
                login(1000);
                try {
                    start.await(5,TimeUnit.SECONDS);
                    receipts.confirm(key(),review(id,line(stock)));
                    return "ok";
                } catch (Conflict e) { return e.getMessage(); }
                finally { clear(); }
            })).toList();
            assertThat(List.of(jobs.get(0).get(10,TimeUnit.SECONDS),jobs.get(1).get(10,TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("ok","RECEIPT_ALREADY_MATCHED");
        } finally { pool.shutdownNow(); }
        assertThat(receipts.verified(stock.packageId()).orElseThrow().receiptId()).isIn(one,two);
        assertThat(purchases.batchUnits(batch.batchId())).hasSize(2);
    }
}
