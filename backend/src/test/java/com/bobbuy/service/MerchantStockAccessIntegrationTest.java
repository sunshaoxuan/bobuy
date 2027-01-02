package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;

import com.bobbuy.model.*;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.repository.TripRepository;
import com.bobbuy.selfdelivery.DeliveryLedger.Outcome;
import com.bobbuy.selfdelivery.DeliveryWork;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantStock.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.jdbc.Sql;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:d4_stock_access;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.rollout.stock-merchants=1000", "bobbuy.rollout.active-trips=1000:9095",
    "bobbuy.seed.force-reset-on-invoke=false"})
@org.springframework.test.context.jdbc.SqlConfig(commentPrefixes={"--","SET LOCAL lock_timeout ="})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql",
      "/db/migration/V79__merchant_price_revision.sql","/db/migration/V82__merchant_receipts.sql",
      "/db/migration/V83__merchant_pick_review.sql","/db/migration/V84__stock_custody.sql",
      "/db/migration/V85__merchant_trip_admission.sql","/db/migration/V86__customer_statements.sql","/db/migration/V87__draft_pricing.sql",
      "/db/migration/V88__order_amendment.sql","/db/migration/V89__merchant_self_delivery.sql",
      "/db/migration/V90__stock_dispositions.sql","/db/migration/V91__merchant_product_basis.sql"})
class MerchantStockAccessIntegrationTest {
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired TripRepository trips;
    @Autowired JdbcClient db;
    @Autowired TripAdmission flow;
    @Autowired TripCustomers members;
    @Autowired MerchantStock stock;
    @Autowired MerchantStockEntry entry;
    @Autowired MerchantStockAccess access;
    @Autowired MerchantPicking picking;
    @Autowired MerchantPriceRevisions prices;
    @Autowired DeliveryWork delivery;

    private final long trip=9095L;
    private final UUID profile=UUID.randomUUID();

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void standaloneStockThroughDeliveryAndStop() {
        store.seed();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "1000",null,List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
        trips.saveAndFlush(new Trip(trip,1000L,"D4",LocalDate.now().plusDays(2),TripStatus.PUBLISHED,null));
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Synthetic')")
                .param(profile).update();
        var product=products.findByMerchantId(1000L).get(0);
        product.setCartEnabled(true);
        product.setVisibilityStatus(ProductVisibility.PUBLIC);
        product.setOrderMethod(OrderMethod.PRE_ORDER);
        product.setCurrency("JPY");
        product.setCatalogData(new ProductCatalogData(Map.of("ja-JP","large"),null,"box",List.of(),null,null,null,null));
        product.setSale(new ProductSale(BigDecimal.valueOf(980),"JPY","box",null,null,1L,1000L,Instant.now(),true));
        products.saveAndFlush(product);

        assertThat(flow.applyConfigured(new MerchantRollout.Pair(1000,trip))).contains(TripAdmission.Mode.ACTIVE);
        members.join(trip,profile);
        assertThat(access.snapshot(trip).entryProfiles()).containsExactly(profile);
        var item=new Item(product.getId(),"large","box","JPY",Mode.PIECE);
        var purchase=new Purchase(null,Instant.now(),List.of(new PurchaseLine(item,
                Collections.nCopies(2,new Piece(BigDecimal.TEN,null)))));
        var units=stock.receive(UUID.randomUUID(),new Intake(purchase,null,null)).units();
        var preview=entry.preview(new MerchantStockEntry.SelectionInput(trip,profile,units));
        assertThat(preview.createOrder()).isTrue();
        var result=entry.confirm(UUID.randomUUID(),preview);
        assertThat(result.orderIds()).hasSize(1);
        var row=access.snapshot(trip).lines().get(0);
        assertThat(row.units()).hasSize(2).allSatisfy(u -> assertThat(u.actions()).contains("KEEP_FOR_CUSTOMER"));
        var first=row.units().get(0).entry().stock().unit();
        stock.move(UUID.randomUUID(),keep(row.target(),first));
        assertThat(stock.trace(first.stockUnitId()).entry().stock().state()).isEqualTo("RESERVED");

        var price=prices.prices(row.target().orderId()).items().stream().filter(i -> i.target()!=null)
                .findFirst().orElseThrow();
        prices.confirm(UUID.randomUUID(),price.target(),"confirmed");
        var token=picking.board(trip).rows().get(0).portions().get(0).token();
        var picked=picking.review(UUID.randomUUID(),new MerchantPicking.Change(token,true)).token();
        assertThat(access.snapshot(trip).lines().get(0).units().get(0).actions()).isEmpty();
        var release=keep(picked.target(),picked.unit());
        assertThatThrownBy(() -> stock.move(UUID.randomUUID(),release)).hasMessageStartingWith("PICK_UNDO_REQUIRED");
        var address=new OrderDeliverySnapshot(1,"Synthetic",null,"Japan","千代田区","A",null,"JP-13101");
        var supplement=UUID.randomUUID();
        delivery.fill(supplement,new DeliveryWork.Fill(picked,address));
        delivery.record(UUID.randomUUID(),new DeliveryWork.Attempt(trip,
                List.of(new DeliveryWork.Unit(picked,0,supplement)),Outcome.DELIVERED,null));
        assertThat(access.snapshot(trip).lines().get(0).units().get(0).actions()).containsExactly("CORRECTION");
        assertThatThrownBy(() -> stock.move(UUID.randomUUID(),release)).hasMessageStartingWith("STOCK_CORRECTION_REQUIRED");

        var retained=stock.trace(first.stockUnitId()).entry().stock().unit();
        var pending=entry.preview(new MerchantStockEntry.SelectionInput(trip,profile,List.of(retained)));
        flow.stop(trip);
        var stopped=access.snapshot(trip);
        assertThat(stopped.entryProfiles()).isEmpty();
        assertThat(stopped.lines()).isEmpty();
        assertThatThrownBy(() -> entry.confirm(UUID.randomUUID(),pending))
                .isInstanceOf(com.bobbuy.api.response.ApiException.class);
        assertThat(stock.trace(first.stockUnitId()).entry().stock().unit()).isEqualTo(retained);
    }

    private Move keep(Target target,Selection unit) {
        return new Move(trip,profile,target,List.of(unit),Action.KEEP_FOR_CUSTOMER,"retain");
    }
}
