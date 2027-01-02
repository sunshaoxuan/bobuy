package com.bobbuy.service;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.service.MerchantDraftSubmission.Input;
import com.bobbuy.service.MerchantMultiDrafts.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.jdbc.Sql;

@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:c2_supply;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@org.springframework.test.context.jdbc.SqlConfig(commentPrefixes={"--","SET LOCAL lock_timeout ="})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V77__merchant_purchase.sql","/db/migration/V79__merchant_price_revision.sql",
      "/db/migration/V82__merchant_receipts.sql","/db/migration/V87__draft_pricing.sql",
      "/db/migration/V88__order_amendment.sql"})
class MerchantPriceSupplyTest {
    @BeforeAll static void prepareAmendmentSchema(@Autowired JdbcClient client) {
        // Replace only the empty Hibernate stub in this private H2 database with V88.
        assertThat(client.sql("select count(*) from bb_order_amendment").query(Integer.class).single()).isZero();
        client.sql("drop table bb_order_amendment").update();
    }

    @Autowired MerchantAmendments amendments;
    @Autowired MerchantDraftSubmission submit;
    @Autowired MerchantMultiDrafts drafts;
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired OrderHeaderRepository orders;
    @Autowired JdbcClient db;
    @MockBean MerchantDraftSubmission.PieceAdmission admission;

    private final UUID profile = UUID.randomUUID();
    private final UUID fragment = UUID.randomUUID();
    private final UUID extra = UUID.randomUUID();
    private final Input input = new Input(1, Map.of(extra,"greeting"));
    private Product product;
    private Long trip;

    @BeforeEach void seed() {
        store.seed();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Synthetic')")
            .param(profile).update();
        trip = store.createTrip(new Trip(null,1000L,"B2",LocalDate.now().plusDays(2),TripStatus.PUBLISHED,null)).getId();
        product = products.findByMerchantId(1000L).get(0);
        product.setMerchantBasis(null);
        product.setCartEnabled(true);
        product.setVisibilityStatus(ProductVisibility.PUBLIC);
        product.setOrderMethod(OrderMethod.PRE_ORDER);
        product.setCurrency("JPY");
        product.setCatalogData(new ProductCatalogData(Map.of("ja-JP","large"),null,"box",List.of(),null,null,null,null));
        product.setSale(new ProductSale(BigDecimal.valueOf(980),"JPY","box",null,null,1L,1000L,Instant.now(),true));
        products.saveAndFlush(product);
        login(1000);
        when(admission.allowed(eq(1000L),argThat(d -> d != null && profile.equals(d.profileId())
            && trip.equals(d.tripId()) && d.content().lines().stream().allMatch(l -> product.getId().equals(l.productId())))))
            .thenReturn(true);
    }

    private void login(long id) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Long.toString(id), null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private Line line(int quantity, Pricing pricing, String spec) {
        return new Line(UUID.randomUUID(),List.of(fragment),product.getId(),spec,quantity,"box",pricing,
            pricing == Pricing.MANUAL ? BigDecimal.valueOf(1200) : null,Match.MATCHED);
    }

    @Autowired MerchantPurchases purchases;
    @MockBean MerchantPurchases.Admission gate;

    private Item item(Mode mode) {
        return new Item(product.getId(),"large","box","JPY",mode);
    }
    private Purchase purchase(Long tripId, int count) {
        return new Purchase(tripId,Instant.parse("2027-01-01T03:00:00Z"),List.of(
            new PurchaseLine(item(Mode.PIECE), Collections.nCopies(count,new Piece(BigDecimal.valueOf(400),null)))));
    }
    private long submitOrder() { return submitOrder(Pricing.DEFAULT); }
    private long submitOrder(Pricing pricing) {
        var content = new Content(Source.PASTE,"JPY",
            List.of(new Fragment(fragment,"four boxes"),new Fragment(extra,"hi")),
            List.of(line(4,pricing,"large")));
        var id = drafts.create(UUID.randomUUID(),new Create(profile,trip,content)).draftId();
        return submit.submit(UUID.randomUUID(),id,input).orderId();
    }
    private List<Demand> confirm(long id) {
        var order = orders.findById(id).orElseThrow();
        order.setStatus(OrderStatus.CONFIRMED);
        orders.saveAndFlush(order);
        when(gate.allowed(1000,trip)).thenReturn(true);
        return purchases.demand(trip).get(0).households();
    }

    @Autowired MerchantPriceRevisions prices;
    @Autowired MerchantReceipts receipts;
    @MockBean MerchantReceipts.Admission receiptGate;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    private MerchantPriceRevisions.Item item(long order, UUID stock) {
        return prices.prices(order).items().stream().filter(i -> i.target() != null
                && i.evidence().unit().stockUnitId().equals(stock)).findFirst().orElseThrow();
    }

    private void revise(MerchantPriceRevisions.Target target, Integer rate) {
        prices.revise(UUID.randomUUID(),new MerchantPriceRevisions.Edit(target,
                rate == null ? null : BigDecimal.valueOf(rate),false,"review"));
    }

    private MerchantReceipts.Upload syntheticUpload(MerchantReceipts.Ticket ticket) {
        // D2 deduplicates image bytes across trips for the same merchant.
        var bytes = (ticket.tripId() + "/" + ticket.number()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return new MerchantReceipts.Upload(ticket,"receipt.jpg",Base64.getEncoder().encodeToString(bytes));
    }

    private MerchantReceipts.Line row(UUID stockId, int net) {
        var stock = purchases.stock(stockId);
        var discount = BigDecimal.valueOf(100);
        var share = new MerchantReceipts.Share(stock.purchaseLineId(),stock.unit(),BigDecimal.valueOf(net),discount);
        return new MerchantReceipts.Line(UUID.randomUUID(),"box",stock.item(),1,null,
                share.net().add(discount),discount,false,List.of(share));
    }

    @MockBean MerchantDraftSubmission.PricingPermission permission;

    @Autowired ProductSaleService sales;

    private List<UUID> allocate(long order) {
        var target = confirm(order).get(0).target();
        var units = purchases.buy(UUID.randomUUID(),purchase(trip,4)).units();
        purchases.apply(UUID.randomUUID(),new Change(target,units,0,null));
        return units.stream().map(Selection::stockUnitId).toList();
    }

    private long deferred() {
        when(permission.allows(eq(1000L),any(),argThat(l -> l != null && l.pricing()==Pricing.PENDING))).thenReturn(true);
        return submitOrder(Pricing.PENDING);
    }

    private void offer(int amount, long revision) {
        product.setSale(new ProductSale(BigDecimal.valueOf(amount),"JPY","box",null,null,revision,1000L,Instant.now(),true));
        product = products.saveAndFlush(product);
    }

    @Test void catalogChanges() {
        long order = deferred();
        assertThat(prices.prices(order).pendingCount()).isEqualTo(4);
        var stock = allocate(order);
        product = products.findById(product.getId()).orElseThrow();
        offer(950,2);
        var automatic = stock.get(0);
        var manual = stock.get(1);
        var frozen = stock.get(2);
        var paid = stock.get(3);
        var original = item(order,automatic).evidence().detail().finalPrice();
        assertThat(original.source()).isEqualTo(MerchantSharePricing.Source.MERCHANT);
        assertThat(original.reference()).isEqualTo(sales.quote(product).orElseThrow().priceToken());
        assertThat(prices.prices(order).knownAmount()).isEqualByComparingTo("3800");
        revise(item(order,automatic).target(),null);
        var before = item(order,automatic);
        assertThat(before.needsRefresh()).isFalse();
        revise(item(order,manual).target(),850);
        revise(item(order,frozen).target(),null);
        prices.confirm(UUID.randomUUID(),item(order,frozen).target(),"checked");
        when(receiptGate.allowed(1000L,trip)).thenReturn(true);
        var ticket = new MerchantReceipts.Ticket(trip,"catalog","store",Instant.now(),"JPY",BigDecimal.valueOf(700));
        var receipt = receipts.upload(UUID.randomUUID(),syntheticUpload(ticket)).receiptId();
        receipts.confirm(UUID.randomUUID(),new MerchantReceipts.Review(receipt,0,List.of(row(paid,700)),Set.of()));
        revise(item(order,paid).target(),null);

        offer(990,3);
        assertThat(item(order,automatic).needsRefresh()).isTrue();
        assertThatThrownBy(() -> prices.confirm(UUID.randomUUID(),before.target(),"stale"))
                .hasMessage("Refresh or review price first");
        revise(before.target(),null);
        var updated = item(order,automatic);
        assertThat(updated.evidence().detail().difference()).isEqualByComparingTo("40");
        assertThat(updated.evidence().detail().finalPrice().reference()).isNotEqualTo(original.reference());
        prices.confirm(UUID.randomUUID(),updated.target(),"updated");
        assertThat(item(order,manual).needsRefresh()).isFalse();
        assertThat(item(order,manual).evidence().detail().difference()).isEqualByComparingTo("140");
        prices.confirm(UUID.randomUUID(),item(order,manual).target(),"manual");
        prices.confirm(UUID.randomUUID(),item(order,paid).target(),"paid");
        assertThat(item(order,paid).evidence().detail().finalPrice().source()).isEqualTo(MerchantSharePricing.Source.ALLOCATED);
        assertThat(item(order,frozen).billable()).isTrue();
        var target = item(order,frozen).target();
        tx.executeWithoutResult(t -> prices.bill(UUID.randomUUID(),target,"catalog-bill"));
        offer(1000,4);
        var billed = item(order,frozen);
        assertThat(billed.needsRefresh()).isFalse();
        assertThat(billed.evidence().detail().statementRef()).isEqualTo("catalog-bill");
        assertThat(billed.evidence().detail().finalPrice()).isEqualTo(original);
        assertThat(billed.evidence().detail().difference()).isEqualByComparingTo("50");
        assertThat(prices.prices(order).knownAmount()).isEqualByComparingTo("3490");
        assertThat(prices.history(order,target.lineId(),target.allocationId())).hasSize(3);
    }

    @Test void snapshotBeforeCatalog() {
        long order = submitOrder();
        var stock = allocate(order).get(0);
        product = products.findById(product.getId()).orElseThrow();
        offer(950,2);
        var share = item(order,stock);
        assertThat(share.evidence().merchantRate().unitPrice()).isEqualByComparingTo("950");
        assertThat(share.evidence().detail().finalPrice().source()).isEqualTo(MerchantSharePricing.Source.ORDER_SNAPSHOT);
        assertThat(share.evidence().detail().finalPrice().amount()).isEqualByComparingTo("980");
        revise(share.target(),null);
        var saved = item(order,stock).target();
        offer(1050,3);
        prices.confirm(UUID.randomUUID(),saved,"snapshot");
        assertThat(item(order,stock).billable()).isTrue();
    }

    private void expectPending(long order) {
        product = products.saveAndFlush(product);
        var result = prices.prices(order);
        assertThat(result.pendingCount()).isEqualTo(4);
        assertThat(result.knownAmount()).isNull();
        assertThat(result.items()).allMatch(i -> i.evidence().merchantRate() == null);
    }

    @Test void missingCatalog() {
        long order = deferred();
        allocate(order);
        product = products.findById(product.getId()).orElseThrow();
        var sale = product.getSale();
        var catalog = product.getCatalogData();
        product.setMerchantBasis(new MerchantProductBasis(MerchantProductBasis.Mode.PIECE,"box",BigDecimal.TEN,"JPY",1));
        product.setSale(null);
        expectPending(order);
        product.setSale(new ProductSale(BigDecimal.TEN,"JPY","box",null,LocalDate.of(2000,1,1),2,1000L,Instant.now(),true));
        expectPending(order);
        product.setSale(new ProductSale(BigDecimal.TEN,"JPY","box",null,null,3,2000L,Instant.now(),true));
        expectPending(order);
        product.setSale(new ProductSale(BigDecimal.TEN,"JPY","bag",null,null,4,1000L,Instant.now(),true));
        expectPending(order);
        product.setSale(sale);
        product.setCurrency("USD");
        expectPending(order);
        product.setCurrency("JPY");
        product.setCatalogData(new ProductCatalogData(Map.of("ja-JP","small"),null,"box",List.of(),null,null,null,null));
        expectPending(order);
        product.setCatalogData(catalog);
        product.setMerchantBasis(new MerchantProductBasis(MerchantProductBasis.Mode.PER_100G,"100g",BigDecimal.TEN,"JPY",2));
        expectPending(order);
        product.setMerchantBasis(null);
        product.setMerchantId(2000L);
        try { expectPending(order); }
        finally {
            product.setMerchantId(1000L);
            products.saveAndFlush(product);
        }
    }

    @Test void verifiedGiftStaysFreeWhenOrdinaryQuantityChanges() throws Exception {
        when(permission.allows(eq(1000L),any(),argThat(l -> l != null && l.pricing()==Pricing.GIFT))).thenReturn(true);
        var gift = new Line(UUID.randomUUID(),List.of(fragment),product.getId(),"large",1,"box",Pricing.GIFT,
                null,Match.MATCHED,PriceMode.PIECE,"sample");
        var regular = line(2,Pricing.DEFAULT,"large");
        var content = new Content(Source.PASTE,"JPY",
                List.of(new Fragment(fragment,"two and a sample"),new Fragment(extra,"hi")),List.of(gift,regular));
        var draft = drafts.create(UUID.randomUUID(),new Create(profile,trip,content)).draftId();
        var result = submit.submit(UUID.randomUUID(),draft,input);
        long order = result.orderId(), freeLine = result.lineIds().get(gift.draftLineId());
        long paidLine = result.lineIds().get(regular.draftLineId());
        var demands = confirm(order);
        var units = purchases.buy(UUID.randomUUID(),purchase(trip,2)).units();
        for (var demand : demands) {
            var unit = units.get(demand.target().lineId()==freeLine ? 0 : 1);
            purchases.apply(UUID.randomUUID(),new Change(demand.target(),List.of(unit),0,null));
        }
        var sample = units.get(0).stockUnitId();
        var sale = units.get(1).stockUnitId();
        when(receiptGate.allowed(1000L,trip)).thenReturn(true);
        var ticket = new MerchantReceipts.Ticket(trip,"gift","store",Instant.now(),"JPY",BigDecimal.valueOf(1300));
        var receipt = receipts.upload(UUID.randomUUID(),syntheticUpload(ticket)).receiptId();
        receipts.confirm(UUID.randomUUID(),new MerchantReceipts.Review(receipt,0,
                List.of(row(sample,600),row(sale,700)),Set.of()));
        assertThat(receipts.verified(sample).orElseThrow().net()).isEqualByComparingTo("600");
        var free = item(order,sample);
        assertThat(free.gift()).isTrue();
        assertThat(free.evidence().detail().finalPrice()).isNull();
        assertThatThrownBy(() -> revise(free.target(),null)).hasMessage("GIFT_NOT_CHARGEABLE");
        assertThatThrownBy(() -> revise(free.target(),500)).hasMessage("GIFT_NOT_CHARGEABLE");
        revise(item(order,sale).target(),null);
        prices.confirm(UUID.randomUUID(),item(order,sale).target(),"checked");
        var before = amendments.state(order);
        assertThatThrownBy(() -> amendments.amend(UUID.randomUUID(),new MerchantAmendments.Input(before,
                List.of(new MerchantAmendments.Edit(freeLine,2,null,null,null)),"increase")))
                .hasMessage("GIFT_INCREASE_FORBIDDEN");
        amendments.amend(UUID.randomUUID(),new MerchantAmendments.Input(before,
                List.of(new MerchantAmendments.Edit(paidLine,1,null,null,null)),"remove spare"));
        assertThat(item(order,sample)).isEqualTo(free);
        assertThat(prices.history(order,freeLine,free.target().allocationId())).isEmpty();
        assertThat(item(order,sale).billable()).isTrue();
        assertThat(prices.prices(order).knownAmount()).isEqualByComparingTo("700");
        assertThat(orders.findById(order).orElseThrow().getTotalAmount()).isEqualTo(980d);

        var headers = new org.springframework.http.HttpHeaders();
        headers.set("X-BOBBUY-ROLE","AGENT");
        headers.set("X-BOBBUY-USER","1000");
        String path = "/api/merchant/share-prices";
        var response = mvc.perform(get(path+"/"+order).headers(headers)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        var rows = json.readTree(response).at("/data/rows");
        assertThat(rows.size()).isEqualTo(2);
        var giftRow = rows.get(0).get("lineId").asLong()==freeLine ? rows.get(0) : rows.get(1);
        assertThat(giftRow.get("lineId").asLong()).isEqualTo(freeLine);
        assertThat(giftRow.get("gift").asBoolean()).isTrue();
        assertThat(giftRow.hasNonNull("target")).isFalse();
        assertThat(giftRow.hasNonNull("detail")).isFalse();
        var edit = new MerchantPriceDesk.Input(free.target(),MerchantPriceDesk.Change.MANUAL,
                BigDecimal.valueOf(500),false,"sample");
        mvc.perform(post(path).headers(headers).header("X-Operation-Id",UUID.randomUUID())
                .contentType("application/json").content(json.writeValueAsBytes(edit))).andExpect(status().isForbidden());
        login(1000);
        assertThat(prices.history(order,freeLine,free.target().allocationId())).isEmpty();
    }

    @Test void amendedQuantityKeepsVerifiedNet() {
        var content = new Content(Source.PASTE,"JPY",
                List.of(new Fragment(fragment,"two boxes"),new Fragment(extra,"hi")),
                List.of(line(2,Pricing.DEFAULT,"large")));
        var draft = drafts.create(UUID.randomUUID(),new Create(profile,trip,content)).draftId();
        long order = submit.submit(UUID.randomUUID(),draft,input).orderId();
        var target = confirm(order).get(0).target();
        var units = purchases.buy(UUID.randomUUID(),purchase(trip,1)).units();
        purchases.apply(UUID.randomUUID(),new Change(target,units,0,null));
        var stock = units.get(0).stockUnitId();

        when(receiptGate.allowed(1000L,trip)).thenReturn(true);
        var ticket = new MerchantReceipts.Ticket(trip,"amend","store",Instant.now(),"JPY",BigDecimal.valueOf(700));
        var upload = syntheticUpload(ticket);
        var receipt = receipts.upload(UUID.randomUUID(),upload).receiptId();
        receipts.confirm(UUID.randomUUID(),new MerchantReceipts.Review(receipt,0,List.of(row(stock,700)),Set.of()));
        var verified = receipts.verified(stock).orElseThrow();
        assertThat(verified.net()).isEqualByComparingTo("700");
        revise(item(order,stock).target(),null);
        prices.confirm(UUID.randomUUID(),item(order,stock).target(),"verified net");
        var allocated = item(order,stock);
        var history = prices.history(order,target.lineId(),allocated.target().allocationId());
        var before = prices.prices(order);
        assertThat(before.knownAmount()).isEqualByComparingTo("1680");
        assertThat(before.estimatedCount()).isOne();
        assertThat(before.amountComplete()).isFalse();

        var edit = new MerchantAmendments.Edit(target.lineId(),1,null,null,null);
        amendments.amend(UUID.randomUUID(),new MerchantAmendments.Input(amendments.state(order),
                List.of(edit),"remove unpurchased box"));
        assertThat(db.sql("select quantity from bb_draft_order_snapshot where order_id=? and line_id=?")
                .params(order,target.lineId()).query(Integer.class).single()).isEqualTo(2);
        assertThat(purchases.demand(trip).get(0).households().get(0).balance()).isEqualTo(new Balance(1,1,0));
        assertThat(receipts.verified(stock)).contains(verified);
        var after = prices.prices(order);
        assertThat(after.items()).containsExactly(allocated);
        assertThat(allocated.evidence().detail().finalPrice().source()).isEqualTo(MerchantSharePricing.Source.ALLOCATED);
        assertThat(allocated.billable()).isTrue();
        assertThat(after.knownAmount()).isEqualByComparingTo(verified.net());
        assertThat(after.amountComplete()).isTrue();
        assertThat(prices.history(order,target.lineId(),allocated.target().allocationId())).isEqualTo(history);
    }

    @Test void partialAllocationAndShortage() {
        long order = submitOrder();
        var target = confirm(order).get(0).target();
        var units = purchases.buy(UUID.randomUUID(),purchase(trip,2)).units();
        var decision = purchases.apply(UUID.randomUUID(),new Change(target,units,1,"sold out"));
        var result = prices.prices(order);
        assertThat(result.shortageCount()).isOne();
        assertThat(result.items()).hasSize(3);
        assertThat(result.estimatedCount()).isEqualTo(3);
        assertThat(result.knownAmount()).isEqualByComparingTo("2940");
        assertThat(result.amountComplete()).isFalse();
        assertThat(result.items().stream().filter(i -> i.target()!=null).map(i -> i.target().allocationId()))
                .containsExactlyInAnyOrderElementsOf(decision.allocations().values());
        assertThat(result.items()).allMatch(i -> i.evidence().detail().finalPrice().source()
                == MerchantSharePricing.Source.ORDER_SNAPSHOT);
        login(2000);
        assertThatThrownBy(() -> prices.prices(order)).isInstanceOf(ApiException.class);
    }

    @Test void fullShortage() {
        long order = submitOrder();
        var target = confirm(order).get(0).target();
        purchases.apply(UUID.randomUUID(),new Change(target,List.of(),4,"sold out"));
        var result = prices.prices(order);
        assertThat(result.items()).isEmpty();
        assertThat(result.knownAmount()).isEqualByComparingTo("0");
        assertThat(result.amountComplete()).isTrue();
    }

    @Test void weightAndConfirmation() {
        long order = submitOrder();
        // Synthetic V74 weighted placement until B2 admits this mode.
        db.sql("update bb_draft_order_snapshot set price_mode='PER_100G' where order_id=?").param(order).update();
        var target = confirm(order).get(0).target();
        var batch = purchases.buy(UUID.randomUUID(),new Purchase(trip,Instant.now(),List.of(
                new PurchaseLine(item(Mode.PER_100G), List.of(new Piece(null,BigDecimal.valueOf(318)),
                        new Piece(null,BigDecimal.valueOf(407)))))));
        purchases.apply(UUID.randomUUID(),new Change(target,batch.units(),2,"sold out"));
        for (var unit : batch.units()) {
            var id = unit.stockUnitId();
            revise(item(order,id).target(),500);
            prices.confirm(UUID.randomUUID(),item(order,id).target(),"weight checked");
        }
        var summary = prices.prices(order);
        assertThat(summary.items()).allMatch(MerchantPriceRevisions.Item::billable);
        assertThat(summary.knownAmount()).isEqualByComparingTo("3625");
        assertThat(summary.amountComplete()).isTrue();
    }

    @Test void lateReceiptAndIsolatedReview() {
        long order = submitOrder();
        var target = confirm(order).get(0).target();
        var units = purchases.buy(UUID.randomUUID(),purchase(trip,4)).units();
        purchases.apply(UUID.randomUUID(),new Change(target,units,0,null));
        var manual = units.get(0).stockUnitId();
        var automatic = units.get(1).stockUnitId();
        var review = units.get(2).stockUnitId();
        revise(item(order,manual).target(),1200);
        var before = item(order,manual).target();
        var frozen = units.get(3).stockUnitId();
        revise(item(order,frozen).target(),null);
        prices.confirm(UUID.randomUUID(),item(order,frozen).target(),"checked");
        var confirmed = item(order,frozen).target();
        tx.executeWithoutResult(t -> prices.bill(UUID.randomUUID(),confirmed,"old-statement"));

        when(receiptGate.allowed(1000L,trip)).thenReturn(true);
        var ticket = new MerchantReceipts.Ticket(trip,"late","store",Instant.now(),"JPY",BigDecimal.valueOf(2480));
        var upload = syntheticUpload(ticket);
        var id = receipts.upload(UUID.randomUUID(),upload).receiptId();
        assertThat(item(order,automatic).evidence().unit().verifiedPayment()).isNull();
        assertThat(item(order,automatic).evidence().detail().finalPrice().amount()).isEqualByComparingTo("980");
        var paid = row(automatic,700);
        var rows = List.of(row(manual,980),paid,row(review,0),row(frozen,800));
        var checked = receipts.confirm(UUID.randomUUID(),new MerchantReceipts.Review(id,0,rows,Set.of()));
        assertThat(checked.reconciled()).isTrue();
        assertThat(item(order,automatic).evidence().unit().verifiedPayment().receiptRef())
                .isEqualTo(id + "/" + paid.lineId() + "/1");
        revise(item(order,frozen).target(),null);
        var billed = item(order,frozen).evidence().detail();
        assertThat(billed.statementRef()).isEqualTo("old-statement");
        assertThat(billed.finalPrice().amount()).isEqualByComparingTo("980");
        assertThat(billed.difference()).isEqualByComparingTo("-180");
        assertThatThrownBy(() -> revise(before,null)).hasMessage("Stale target");
        revise(item(order,manual).target(),null);
        var protectedPrice = item(order,manual).evidence().detail();
        assertThat(protectedPrice.finalPrice().amount()).isEqualByComparingTo("1200");
        assertThat(protectedPrice.difference()).isEqualByComparingTo("-220");
        assertThat(item(order,review).evidence().unit().receiptIssue()).isEqualTo("RECEIPT_REVIEW");
        assertThatThrownBy(() -> revise(item(order,review).target(),null)).hasMessage("RECEIPT_REVIEW");
        revise(item(order,automatic).target(),null);
        prices.confirm(UUID.randomUUID(),item(order,automatic).target(),"verified");
        var ready = item(order,automatic);
        assertThat(ready.billable()).isTrue();
        assertThat(ready.evidence().detail().finalPrice().amount()).isEqualByComparingTo("700");
        tx.executeWithoutResult(t -> prices.bill(UUID.randomUUID(),ready.target(),"statement"));
        assertThat(item(order,automatic).billable()).isFalse();
        assertThat(item(order,automatic).evidence().detail().statementRef()).isEqualTo("statement");
    }

    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;

    @Test void catalogReceiptHttp() throws Exception {
        long order = deferred();
        var line = confirm(order).get(0).target();
        var units = purchases.buy(UUID.randomUUID(),purchase(trip,1)).units();
        purchases.apply(UUID.randomUUID(),new Change(line,units,0,null));
        var stock = units.get(0).stockUnitId();
        var headers = new org.springframework.http.HttpHeaders();
        headers.set("X-BOBBUY-ROLE","AGENT");
        headers.set("X-BOBBUY-USER","1000");
        String path = "/api/merchant/share-prices";
        String view = path+"/"+order;
        var initial = mvc.perform(get(view).headers(headers)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].detail.finalPrice.source").value("MERCHANT"))
                .andExpect(jsonPath("$.data.rows[0].detail.finalPrice.amount").value(980))
                .andReturn().getResponse().getContentAsByteArray();
        var target = json.treeToValue(json.readTree(initial).at("/data/rows/0/target"),MerchantPriceRevisions.Target.class);
        for (var change : List.of(MerchantPriceDesk.Change.MANUAL, MerchantPriceDesk.Change.CONFIRM,
                MerchantPriceDesk.Change.REFRESH)) {
            if (change == MerchantPriceDesk.Change.REFRESH) {
                login(1000);
                when(receiptGate.allowed(1000L,trip)).thenReturn(true);
                var ticket = new MerchantReceipts.Ticket(trip,"late-http","store",Instant.now(),"JPY",BigDecimal.valueOf(700));
                var receipt = receipts.upload(UUID.randomUUID(),syntheticUpload(ticket)).receiptId();
                receipts.confirm(UUID.randomUUID(),new MerchantReceipts.Review(receipt,0,List.of(row(stock,700)),Set.of()));
                var late = mvc.perform(get(view).headers(headers)).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.rows[0].refresh").value(true))
                        .andExpect(jsonPath("$.data.rows[0].detail.defaultPrice.source").value("ALLOCATED"))
                        .andExpect(jsonPath("$.data.rows[0].detail.finalPrice.amount").value(850))
                        .andReturn().getResponse().getContentAsByteArray();
                target = json.treeToValue(json.readTree(late).at("/data/rows/0/target"),MerchantPriceRevisions.Target.class);
            }
            var edit = new MerchantPriceDesk.Input(target,change,
                    change == MerchantPriceDesk.Change.MANUAL ? BigDecimal.valueOf(850) : null,false,"checked");
            mvc.perform(post(path).headers(headers).header("X-Operation-Id",UUID.randomUUID())
                    .contentType("application/json").content(json.writeValueAsBytes(edit))).andExpect(status().isOk());
            var updated = mvc.perform(get(view).headers(headers)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.rows[0].refresh").value(false))
                    .andExpect(jsonPath("$.data.rows[0].detail.finalPrice.source").value("MANUAL"))
                    .andExpect(jsonPath("$.data.rows[0].detail.finalPrice.amount").value(850))
                    .andReturn().getResponse().getContentAsByteArray();
            target = json.treeToValue(json.readTree(updated).at("/data/rows/0/target"),MerchantPriceRevisions.Target.class);
        }
        mvc.perform(get(view+"/"+target.lineId()+"/"+target.allocationId()).headers(headers))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].evidence.detail.defaultPrice.source").value("MERCHANT"))
                .andExpect(jsonPath("$.data[1].evidence.detail.state").value("CONFIRMED"))
                .andExpect(jsonPath("$.data[2].evidence.detail.state").value("CONFIRMED"))
                .andExpect(jsonPath("$.data[2].evidence.detail.defaultPrice.amount").value(700))
                .andExpect(jsonPath("$.data[2].evidence.detail.difference").value(-150));
    }

    @Test void priceDeskHttp() throws Exception {
        long order = submitOrder();
        db.sql("update bb_draft_order_snapshot set price_mode='PER_100G',snapshot_rate=null,quote_ref=null where order_id=?")
                .param(order).update();
        var line = confirm(order).get(0).target();
        var batch = purchases.buy(UUID.randomUUID(),new Purchase(trip,Instant.now(),List.of(
                new PurchaseLine(item(Mode.PER_100G),List.of(new Piece(null,BigDecimal.valueOf(318)))))));
        purchases.apply(UUID.randomUUID(),new Change(line,batch.units(),0,null));
        var headers = new org.springframework.http.HttpHeaders();
        headers.set("X-BOBBUY-ROLE","AGENT");
        headers.set("X-BOBBUY-USER","1000");
        String path = "/api/merchant/share-prices";
        String view = path+"/"+order;
        mvc.perform(get(view).headers(headers)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0].detail.state").value("PENDING"));
        login(1000);
        var target = prices.prices(order).items().get(0).target();
        var key = UUID.randomUUID();
        var edit = new MerchantPriceDesk.Input(target,MerchantPriceDesk.Change.MANUAL,BigDecimal.valueOf(1590),true,"label");
        var save = post(path).headers(headers).header("X-Operation-Id",key).contentType("application/json")
                .content(json.writeValueAsBytes(edit));
        when(gate.allowed(1000,trip)).thenReturn(false);
        mvc.perform(save).andExpect(status().isForbidden());
        when(gate.allowed(1000,trip)).thenReturn(true);
        mvc.perform(save).andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(1));
        mvc.perform(save).andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(1));
        mvc.perform(get("/api/merchant/operations/price-revision/"+key).headers(headers)).andExpect(status().isOk());
        login(1000);
        var updated = prices.prices(order).items().get(0).target();
        var check = new MerchantPriceDesk.Input(updated,MerchantPriceDesk.Change.CONFIRM,null,false,"checked");
        mvc.perform(post(path).headers(headers).header("X-Operation-Id",UUID.randomUUID()).contentType("application/json")
                .content(json.writeValueAsBytes(check))).andExpect(status().isOk());
        mvc.perform(get(view+"/"+target.lineId()+"/"+target.allocationId()).headers(headers))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[1].evidence.detail.finalPrice.amount").value(1590));
        mvc.perform(post(path).headers(headers).header("X-Operation-Id",UUID.randomUUID()).contentType("application/json")
                .content(json.writeValueAsBytes(edit))).andExpect(status().isConflict());
        headers.set("X-BOBBUY-USER","2000");
        mvc.perform(get(view).headers(headers)).andExpect(status().isForbidden());
    }
}
