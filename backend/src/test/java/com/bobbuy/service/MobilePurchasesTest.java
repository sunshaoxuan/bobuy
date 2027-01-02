package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantPurchases.Conflict;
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

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:d1_mobile;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.product-basis.enabled=true","bobbuy.product-basis.merchants=1000","bobbuy.field-label.enabled=true","bobbuy.field-label.merchants=1000","bobbuy.mobile-purchase.enabled=true","bobbuy.seed.force-reset-on-invoke=false"})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V75__merchant_request_units.sql", "/db/migration/V77__merchant_purchase.sql",
      "/db/migration/V84__stock_custody.sql", "/db/migration/V82__merchant_receipts.sql",
      "/db/migration/V85__merchant_trip_admission.sql", "/db/migration/V91__merchant_product_basis.sql"})
class MobilePurchasesTest {
    @Autowired MerchantDraftSubmission submit;
    @Autowired MerchantMultiDrafts drafts;
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired OrderHeaderRepository orders;
    @Autowired JdbcClient db;
    @Autowired TripAdmission flow;
    @MockBean TripAdmission.SyntheticPermit permit;

    private final UUID profile = UUID.randomUUID();
    private final UUID fragment = UUID.randomUUID();
    private final UUID extra = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();
    private final Input input = new Input(1, Map.of(extra,"greeting"));
    private Product product;
    private Long trip;

    @BeforeEach void seed() {
        store.seed();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Synthetic')")
            .param(profile).update();
        trip = store.createTrip(new Trip(null,1000L,"B2",LocalDate.now().plusDays(2),TripStatus.PUBLISHED,null)).getId();
        product = products.findByMerchantId(1000L).get(0);
        product.setCartEnabled(true);
        product.setMerchantBasis(null);
        product.setVisibilityStatus(ProductVisibility.PUBLIC);
        product.setOrderMethod(OrderMethod.PRE_ORDER);
        product.setCurrency("JPY");
        product.setCatalogData(new ProductCatalogData(Map.of("ja-JP","large"),null,"box",List.of(),null,null,null,null));
        product.setSale(new ProductSale(BigDecimal.valueOf(980),"JPY","box",null,null,1L,1000L,Instant.now(),true));
        products.saveAndFlush(product);
        login(1000);
    }

    private void activate() {
        when(permit.includes(1000,trip)).thenReturn(true);
        flow.activate(trip);
    }

    private void login(long id) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Long.toString(id), null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private Line line(int quantity, Pricing pricing, String spec) {
        if (product.getMerchantBasis()!=null)
            return new Line(UUID.randomUUID(),List.of(fragment),product.getId(),spec,quantity,"100g",pricing,
                    null,Match.MATCHED,PriceMode.PER_100G,null);
        return new Line(UUID.randomUUID(),List.of(fragment),product.getId(),spec,quantity,"box",pricing,
            pricing == Pricing.MANUAL ? BigDecimal.valueOf(1200) : null,Match.MATCHED);
    }

    @Autowired MerchantPurchases purchases;

    private long submitOrder() {
        activate();
        var content = new Content(Source.PASTE,"JPY",
            List.of(new Fragment(fragment,"four boxes"),new Fragment(extra,"hi")),
            List.of(line(4,Pricing.DEFAULT,"large"),line(2,Pricing.DEFAULT,"large")));
        var id = drafts.create(UUID.randomUUID(),new Create(profile,trip,content)).draftId();
        return submit.submit(UUID.randomUUID(),id,input).orderId();
    }
    private List<Demand> confirm(long id) {
        var order = orders.findById(id).orElseThrow();
        order.setStatus(OrderStatus.CONFIRMED);
        orders.saveAndFlush(order);
        return purchases.demand(trip).get(0).households();
    }
    @Autowired MobilePurchases mobile;
    private MobilePurchases.Input request(List<MobilePurchases.Split> splits) {
        var row = mobile.board(trip).rows().get(0);
        return new MobilePurchases.Input(trip,row.summary().item(),Instant.now(),
                row.quote()==null ? null : row.quote().priceToken(),splits);
    }

    @Test void partialReplayAndStop() {
        var rows = confirm(submitOrder());
        var bought = new Piece(BigDecimal.valueOf(980),null);
        var first = rows.stream().filter(r -> r.balance().requested()==4).findFirst().orElseThrow().target();
        var input = request(List.of(new MobilePurchases.Split(first,Collections.nCopies(3,bought),0,null)));
        assertThat(mobile.board(trip).rows().get(0).summary().households().get(0).descriptions().get(0).text())
                .isEqualTo("four boxes");
        var receipt = mobile.save(trip,key,input);
        assertThat(receipt.decisions().get(0).balance().pending()).isOne();
        assertThat(mobile.save(trip,key,input)).isEqualTo(receipt);
        assertThatThrownBy(() -> mobile.save(trip,UUID.randomUUID(),input)).isInstanceOf(Conflict.class);
        var shortage = request(List.of(new MobilePurchases.Split(receipt.decisions().get(0).target(),List.of(),1,"sold out")));
        assertThat(mobile.save(trip,UUID.randomUUID(),shortage).batch()).isNull();
        when(permit.includes(1000,trip)).thenReturn(false);
        assertThat(mobile.board(trip).legacy()).isFalse();
        assertThat(mobile.board(trip).writable()).isFalse();
        assertThat(mobile.result(trip,key)).isEqualTo(receipt);
        assertThatThrownBy(() -> mobile.save(trip,UUID.randomUUID(),shortage)).isInstanceOf(Conflict.class);
        login(2000);
        assertThatThrownBy(() -> mobile.board(trip)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> mobile.result(trip,key)).isInstanceOf(ApiException.class);
    }

    @Test void readOnlyBeforeFirstPurchase() {
        var first = confirm(submitOrder()).get(0);
        assertThat(mobile.board(trip).writable()).isTrue();
        var input = request(List.of(new MobilePurchases.Split(first.target(),
                List.of(new Piece(BigDecimal.valueOf(980),null)),0,null)));
        when(permit.includes(1000,trip)).thenReturn(false);
        assertReadOnly(input);
        when(permit.includes(1000,trip)).thenReturn(true);
        flow.stop(trip);
        assertReadOnly(input);
    }

    private void assertReadOnly(MobilePurchases.Input input) {
        var board = mobile.board(trip);
        assertThat(board.legacy()).isFalse();
        assertThat(board.writable()).isFalse();
        assertThat(board.photos()).isFalse();
        assertThat(board.rows().get(0).summary().total().pending()).isEqualTo(6);
        assertThatThrownBy(() -> mobile.listingCategories(trip)).isInstanceOf(Conflict.class);
        assertThatThrownBy(() -> mobile.save(trip,key,input)).isInstanceOf(Conflict.class);
    }

    @Test void rollbackAndRetry() {
        assertThat(mobile.board(trip).legacy()).isTrue();
        var rows = confirm(submitOrder());
        var a = new MobilePurchases.Split(rows.get(0).target(),List.of(new Piece(BigDecimal.TEN,null)),0,null);
        var b = new MobilePurchases.Split(rows.get(1).target(),List.of(),1," ");
        var invalid = request(List.of(a,b));
        assertThatThrownBy(() -> mobile.save(trip,key,invalid)).isInstanceOf(Conflict.class);
        assertThat(mobile.board(trip).rows().get(0).summary().total().pending()).isEqualTo(6);
        assertThat(db.sql("select count(*) from bb_purchase_batch where trip_id=?").param(trip)
                .query(Integer.class).single()).isZero();
        var valid = request(List.of(a,new MobilePurchases.Split(b.target(),List.of(),1,"missing")));
        assertThat(mobile.save(trip,key,valid).decisions()).hasSize(2);
        assertThatThrownBy(() -> mobile.save(trip,key,invalid)).isInstanceOf(MerchantOperations.Conflict.class);
    }

    @Test void weightedAndFrozen() {
        product = products.findById(product.getId()).orElseThrow();
        product.setMerchantBasis(new MerchantProductBasis(MerchantProductBasis.Mode.PER_100G,"100g",null,"JPY",1L));
        product.setSale(new ProductSale(BigDecimal.valueOf(398),"JPY","100g",null,null,1L,1000L,Instant.now(),true));
        products.saveAndFlush(product);
        var rows = confirm(submitOrder());
        var row = mobile.board(trip).rows().get(0);
        assertThat(row.summary().item().mode()).isEqualTo(MerchantPurchases.Mode.PER_100G);
        assertThat(row.summary().item().unit()).isEqualTo("100g");
        assertThat(row.quote().unit()).isEqualTo("100g");
        assertThat(row.quote().amount()).isEqualByComparingTo("398");
        var a = new Piece(BigDecimal.valueOf(5970),BigDecimal.valueOf(1500));
        var b = new Piece(BigDecimal.valueOf(4776),BigDecimal.valueOf(1200));
        var input = request(List.of(
                new MobilePurchases.Split(rows.get(1).target(),List.of(a),0,null),
                new MobilePurchases.Split(rows.get(0).target(),List.of(b),0,null)));
        var stale = new MobilePurchases.Input(trip,input.item(),input.purchasedAt(),"expired",input.splits());
        assertThatThrownBy(() -> mobile.save(trip,key,stale)).isInstanceOf(Conflict.class);
        var saved = mobile.save(trip,key,input);
        var stock = purchases.batchUnits(saved.batch().batchId());
        assertThat(stock).extracting(Stock::lineId).containsExactly(rows.get(1).target().lineId(),rows.get(0).target().lineId());
        assertThat(stock.get(0).piece().grams()).isEqualByComparingTo("1500");
        assertThat(stock.get(1).piece().grams()).isEqualByComparingTo("1200");
        assertThat(stock.get(0).packageId()).isNotEqualTo(stock.get(1).packageId());
        db.sql("update bb_trip set status='COMPLETED' where id=?").param(trip).update();
        assertThat(mobile.board(trip).writable()).isFalse();
        var next = request(List.of(new MobilePurchases.Split(saved.decisions().get(0).target(),List.of(a),0,null)));
        assertThatThrownBy(() -> mobile.save(trip,UUID.randomUUID(),next)).isInstanceOf(Conflict.class);
    }

    @MockBean FieldLabelListing listings;
    @org.springframework.boot.test.mock.mockito.SpyBean FieldLabelPilot pilot;
    @Autowired CostcoPinnedStageReviewer reviewer;

    @Test void listingCategoriesRequireTripAdmission() {
        assertThatThrownBy(() -> mobile.listingCategories(trip)).isInstanceOf(Conflict.class);
        activate();
        assertThat(mobile.listingCategories(trip)).isEqualTo(reviewer.archiveCategoryOptions());
        assertThat(mobile.board(trip).photos()).isTrue();
        when(pilot.allowed(1000L)).thenReturn(false);
        assertThat(mobile.board(trip).photos()).isFalse();
        assertThat(mobile.board(trip).writable()).isTrue();
        assertThatThrownBy(() -> mobile.listingCategories(trip)).isInstanceOf(Conflict.class);
        login(2000);
        assertThatThrownBy(() -> mobile.listingCategories(trip)).isInstanceOf(ApiException.class);
    }

    @Test void listingPrivateQuote() {
        var first = confirm(submitOrder()).get(0);
        var current = products.findById(product.getId()).orElseThrow();
        current.setVisibilityStatus(ProductVisibility.DRAFTER_ONLY);
        products.saveAndFlush(current);
        assertThat(mobile.board(trip).rows().get(0).quote()).isNull();
        when(listings.origin(1000,current.getId())).thenReturn(new FieldLabelListing.Binding(
                current.getId(),current.getRecordVersion(),true,"box","PENDING",null));
        var input = request(List.of(new MobilePurchases.Split(first.target(),
                List.of(new Piece(BigDecimal.valueOf(980),null)),0,null)));
        assertThat(input.priceToken()).isNotBlank();
        assertThat(mobile.save(trip,key,input).batch().units()).hasSize(1);
        assertThat(products.findById(product.getId()).orElseThrow().getVisibilityStatus())
                .isEqualTo(ProductVisibility.DRAFTER_ONLY);
    }

    @Test void currentAllocationOnly() {
        activate();
        for (int n : List.of(2,2,1)) {
            UUID person=UUID.randomUUID();
            db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,?)")
                    .params(person,person.toString()).update();
            var content=new Content(Source.PASTE,"JPY",List.of(new Fragment(fragment,person.toString())),
                    List.of(line(n,Pricing.DEFAULT,"large")));
            var id=drafts.create(UUID.randomUUID(),new Create(person,trip,content)).draftId();
            confirm(submit.submit(UUID.randomUUID(),id,new Input(1,Map.of())).orderId());
        }
        var rows=mobile.board(trip).rows().get(0).summary().households();
        assertThat(rows).hasSize(3);
        var splits=rows.stream().limit(2).map(h->new MobilePurchases.Split(h.target(),
                List.of(new Piece(BigDecimal.TEN,null)),0,null)).toList();
        mobile.save(trip,key,request(splits));
        for (int i=0;i<2;i++) {
            var t=rows.get(i).target();
            var stock=purchases.allocations(t.orderId(),t.lineId()).get(0);
            db.sql("""
                insert into bb_stock_event(stock_unit_id,revision,actor_id,operation_id,action,allocation_id,reason)
                values (?,1,1000,?,'ADD',?,'fixture')
                """).params(stock.unit().stockUnitId(),UUID.randomUUID(),i==0?stock.allocationId():UUID.randomUUID()).update();
        }
        var row=mobile.board(trip).rows().get(0);
        var total=row.summary().total();
        assertThat(List.of(total.requested(),row.prepared(),total.allocated()-row.prepared(),total.pending()))
                .containsExactly(5,1,1,3);
    }

    @Test void linkSourcesWithoutOrdering() {
        activate();
        var line=new Line(UUID.randomUUID(),List.of(fragment),null,"large",2,"box",Pricing.DEFAULT,null,Match.UNMATCHED);
        var c=new Content(Source.PASTE,"JPY",List.of(new Fragment(fragment,"two"),new Fragment(extra,"tea")),List.of(line));
        drafts.create(UUID.randomUUID(),new Create(profile,null,c));
        var id=drafts.create(UUID.randomUUID(),new Create(profile,trip,c)).draftId();
        assertThat(mobile.board(trip).sources()).hasSize(2).allMatch(s->s.draft().equals(id));
        var link=new MobileDemand.Link(id,1,line.draftLineId(),null,product.getId(),null);
        mobile.link(trip,key,link);
        assertThatThrownBy(()->mobile.link(trip,UUID.randomUUID(),link)).isInstanceOf(Conflict.class);
        var current=products.findById(product.getId()).orElseThrow();
        current.setVisibilityStatus(ProductVisibility.DRAFTER_ONLY);
        current=products.saveAndFlush(current);
        when(listings.origin(1000,current.getId())).thenReturn(new FieldLabelListing.Binding(
                current.getId(),current.getRecordVersion(),true,"box","PENDING",null));
        var token=sales.effectiveAt(current,sales.now()).orElseThrow().priceToken();
        var photo=new MobileDemand.Link(id,2,null,extra,current.getId(),token);
        when(permit.includes(1000,trip)).thenReturn(false);
        assertThatThrownBy(()->mobile.link(trip,UUID.randomUUID(),photo)).isInstanceOf(Conflict.class);
        when(permit.includes(1000,trip)).thenReturn(true);
        mobile.link(trip,UUID.randomUUID(),photo);
        var d=drafts.get(id);
        assertThat(d.content().fragments()).isEqualTo(c.fragments());
        assertThat(d.content().lines()).hasSize(2).allMatch(l->product.getId().equals(l.productId()));
        assertThat(d.revision()).isEqualTo(3);
        assertThat(d.orderId()).isNull();
        assertThat(mobile.board(trip).sources()).isEmpty();
        assertThat(mobile.board(trip).rows()).isEmpty();
    }

    @Autowired ProductSaleService sales;
}
