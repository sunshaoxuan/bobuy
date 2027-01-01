package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantPicking.*;
import com.bobbuy.service.MerchantPicking.Change;
import com.bobbuy.service.MerchantPicking.State;
import com.bobbuy.service.MerchantPicking.Receipt;
import org.springframework.transaction.support.TransactionTemplate;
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
    "spring.datasource.url=jdbc:h2:mem:d3_pick;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false"})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V77__merchant_purchase.sql", "/db/migration/V83__merchant_pick_review.sql"})
class MerchantPickingTest {
    @Autowired MerchantDraftSubmission submit;
    @Autowired MerchantMultiDrafts drafts;
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired OrderHeaderRepository orders;
    @Autowired JdbcClient db;
    @MockBean MerchantDraftSubmission.PieceAdmission admission;

    private UUID profile = UUID.randomUUID();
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
        product.setCategoryId("fruit");
        product.setCartEnabled(true);
        product.setVisibilityStatus(ProductVisibility.PUBLIC);
        product.setOrderMethod(OrderMethod.PRE_ORDER);
        product.setCurrency("JPY");
        product.setCatalogData(new ProductCatalogData(Map.of("ja-JP","large"),null,"box",List.of(),null,null,null,null));
        product.setSale(new ProductSale(BigDecimal.valueOf(980),"JPY","box",null,null,1L,1000L,Instant.now(),true));
        products.saveAndFlush(product);
        login(1000);
        when(enabled.allowed(1000,trip)).thenReturn(true);
        when(evidence.current(any())).thenReturn(new Facts(Receipt.MISSING,true,false));
        when(admission.allowed(eq(1000L),argThat(d -> d != null && d.profileId() != null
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
    private long submitOrder() {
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
        when(gate.allowed(1000,trip)).thenReturn(true);
        return purchases.demand(trip).get(0).households();
    }

    @Autowired MerchantPicking picking;
    @Autowired TransactionTemplate tx;
    @MockBean MerchantPicking.Admission enabled;
    @MockBean MerchantPicking.Evidence evidence;

    private Demand four(long order) {
        return confirm(order).stream().filter(d -> d.target().orderId()==order && d.balance().requested()==4)
                .findFirst().orElseThrow();
    }
    private List<Portion> portions() {
        return picking.board(trip).rows().stream().flatMap(r -> r.portions().stream()).toList();
    }
    private Token allocate(long order) {
        var t = four(order).target();
        var units = purchases.buy(UUID.randomUUID(),purchase(trip,1)).units();
        purchases.apply(UUID.randomUUID(),new MerchantPurchases.Change(t,units,1,"sold out"));
        return portions().stream().map(Portion::token).filter(x -> x.target().orderId()==order).findFirst().orElseThrow();
    }
    private void deliver(Token t) {
        tx.executeWithoutResult(status -> picking.requireDeliverable(t));
    }
    private void remove(Token t) {
        tx.executeWithoutResult(status -> picking.requireRemovable(t));
    }

    @Test void projectionsAndRetries() {
        UUID first = profile;
        var a = allocate(submitOrder());
        profile = UUID.randomUUID();
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Other')")
                .param(profile).update();
        var b = allocate(submitOrder());
        var board = picking.board(trip);
        assertThat(board.byCategory().get("fruit")).hasSize(4);
        var row = board.byCategory().get("fruit").stream().filter(r -> r.demand().target().equals(a.target()))
                .findFirst().orElseThrow();
        assertThat(row.demand().balance()).isEqualTo(new Balance(4,1,1));
        assertThat(row.portions()).hasSize(1);
        assertThat(row.portions().get(0).receipt()).isEqualTo(Receipt.MISSING);
        assertThatThrownBy(() -> deliver(a)).hasMessageStartingWith("PICK_NOT_DELIVERABLE");
        var change = new Change(row.portions().get(0).token(),true);
        var result = picking.review(key,change);
        assertThat(picking.review(key,change)).isEqualTo(result);
        assertThat(picking.result(key)).isEqualTo(result);
        assertThatThrownBy(() -> picking.review(key,new Change(a,false))).isInstanceOf(MerchantOperations.Conflict.class);
        assertThatThrownBy(() -> picking.review(UUID.randomUUID(),change)).hasMessageStartingWith("PICK_STALE");
        deliver(result.token());
        var updated = picking.board(trip);
        assertThat(updated.byPerson().get(first)).flatExtracting(Row::portions)
                .extracting(Portion::token).containsExactly(result.token());
        assertThat(updated.byPerson().get(profile)).flatExtracting(Row::portions)
                .extracting(Portion::token).containsExactly(b);
        assertThat(updated.byItem().get(item(Mode.PIECE))).flatExtracting(Row::portions)
                .extracting(Portion::state).containsExactlyInAnyOrder(State.PICKED,State.READY);
        var wrong = new Token(trip,first,b.target(),b.allocationId(),b.unit(),0);
        assertThatThrownBy(() -> picking.review(UUID.randomUUID(),new Change(wrong,true)))
                .hasMessageStartingWith("PICK_TARGET");
        var swapped = new Token(trip,first,a.target(),b.allocationId(),b.unit(),0);
        assertThatThrownBy(() -> picking.review(UUID.randomUUID(),new Change(swapped,true)))
                .hasMessageStartingWith("PICK_ALLOCATION");
        login(2000);
        assertThatThrownBy(() -> picking.board(trip)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> picking.review(key,change)).isInstanceOf(ApiException.class);
    }

    @Test void packagesAndRemoval() {
        long id = submitOrder();
        db.sql("update bb_draft_order_snapshot set price_mode='PER_100G' where order_id=?").param(id).update();
        var t = four(id).target();
        var batch = purchases.buy(key,new Purchase(trip,Instant.now(),List.of(new PurchaseLine(item(Mode.PER_100G),
                List.of(new Piece(null,BigDecimal.valueOf(318)),new Piece(null,BigDecimal.valueOf(407)))))));
        purchases.apply(key,new MerchantPurchases.Change(t,batch.units(),2,"out"));
        var list = portions();
        assertThat(list).hasSize(2);
        var a = picking.review(key,new Change(list.get(0).token(),true)).token();
        var b = picking.review(UUID.randomUUID(),new Change(list.get(1).token(),true)).token();
        assertThatThrownBy(() -> remove(a)).hasMessageStartingWith("PICK_UNDO_REQUIRED");
        when(evidence.current(argThat(s -> s != null && a.allocationId().equals(s.allocationId()))))
                .thenReturn(new Facts(Receipt.UNKNOWN,false,false));
        assertThatThrownBy(() -> deliver(a)).hasMessageStartingWith("PICK_NOT_DELIVERABLE");
        deliver(b);
        db.sql("update bb_stock_unit set revision=revision+1,grams=325 where id=?").param(list.get(0).packageId()).update();
        assertThatThrownBy(() -> deliver(a)).hasMessageStartingWith("PURCHASE_STALE");
        var changed = portions();
        assertThat(changed.get(0).state()).isEqualTo(State.DIFFERENCE);
        assertThat(changed.get(0).grams()).isEqualByComparingTo("325");
        assertThat(changed.get(1).deliverable()).isTrue();
        var fresh = changed.get(0).token();
        assertThatThrownBy(() -> remove(fresh)).hasMessageStartingWith("PICK_UNDO_REQUIRED");
        var again = picking.review(UUID.randomUUID(),new Change(fresh,true));
        var undone = picking.review(UUID.randomUUID(),new Change(again.token(),false));
        tx.executeWithoutResult(status -> {
            picking.requireRemovable(undone.token());
            db.sql("delete from bb_purchase_allocation where id=?").param(a.allocationId()).update();
            db.sql("update bb_stock_unit set state='AVAILABLE',revision=revision+1 where id=?")
                    .param(a.unit().stockUnitId()).update();
        });
        assertThat(db.sql("select count(*) from bb_pick_review where allocation_id=?").param(a.allocationId())
                .query(Integer.class).single()).isEqualTo(3);
        assertThat(portions()).extracting(Portion::token).containsExactly(b);
    }

    @Test void admissionAndFreeze() {
        long id = submitOrder();
        var a = allocate(id);
        when(enabled.allowed(1000,trip)).thenReturn(false);
        assertThatThrownBy(() -> picking.review(key,new Change(a,true))).hasMessageStartingWith("PICK_DISABLED");
        when(enabled.allowed(1000,trip)).thenReturn(true);
        when(evidence.current(any())).thenReturn(new Facts(Receipt.MATCHED,true,true));
        assertThatThrownBy(() -> remove(a)).hasMessageStartingWith("PICK_FROZEN");
        when(evidence.current(any())).thenReturn(new Facts(Receipt.MATCHED,true,false));
        var t = a.target();
        var stale = new Target(id,t.lineId(),t.orderRevision(),t.revision()+1);
        var old = new Token(trip,profile,stale,a.allocationId(),a.unit(),0);
        assertThatThrownBy(() -> picking.review(key,new Change(old,true))).hasMessageStartingWith("PICK_TARGET");
        var order = orders.findById(id).orElseThrow();
        order.setBillingConfirmedAt(LocalDateTime.now());
        orders.saveAndFlush(order);
        assertThatThrownBy(() -> picking.review(key,new Change(a,true))).hasMessageStartingWith("PICK_TARGET");
    }
}
