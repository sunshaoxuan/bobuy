package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.doReturn;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.repository.ProductRepository;
import com.bobbuy.repository.TripRepository;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.service.MerchantRollout.Pair;
import com.bobbuy.service.MerchantStock.Intake;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.jdbc.Sql;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:c3_rollout;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false", "bobbuy.rollout.stock-merchants=1000",
    "bobbuy.rollout.active-trips=1000:9001,1000:9002,1000:9003",
    "bobbuy.rollout.stop-trips=1000:9004"})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V75__merchant_request_units.sql","/db/migration/V77__merchant_purchase.sql",
      "/db/migration/V82__merchant_receipts.sql", "/db/migration/V84__stock_custody.sql",
      "/db/migration/V85__merchant_trip_admission.sql"})
class MerchantRolloutTest {
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired TripRepository trips;
    @Autowired JdbcClient db;
    @Autowired MerchantPurchases purchases;
    @Autowired MerchantStock stock;
    @Autowired MerchantRequests requests;
    @Autowired TripAdmission flow;
    @SpyBean MerchantRollout config;
    private final UUID profile = UUID.randomUUID();
    private Product product;

    void login(long owner) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Long.toString(owner),null,List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
    }

    @BeforeEach void seed() {
        store.seed();
        login(1000);
        db.sql("insert into bb_merchant_customer_profile(id,merchant_id,alias) values (?,1000,'Synthetic')")
                .param(profile).update();
        product=products.findByMerchantId(1000L).get(0);
        product.setCurrency("JPY");
        product.setCatalogData(new ProductCatalogData(Map.of("ja-JP","large"),null,"box",List.of(),null,null,null,null));
        product.setSale(new ProductSale(BigDecimal.valueOf(980),"JPY","box",null,null,1L,1000L,Instant.now(),true));
        products.saveAndFlush(product);
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    Purchase buy(Long trip) {
        var item = new Item(product.getId(),"large","box","JPY",Mode.PIECE);
        return new Purchase(trip,Instant.parse("2025-01-01T00:00:00Z"),
                List.of(new PurchaseLine(item,List.of(new Piece(BigDecimal.TEN,null)))));
    }

    @Test void standaloneAndRequestStockReplayAfterWithdrawal() {
        assertThat(flow.standaloneStockAllowed()).isTrue();
        var key = UUID.randomUUID();
        var batch = purchases.buy(key,buy(null));
        assertThat(batch.tripId()).isNull();
        var reserve = requests.create(UUID.randomUUID(),new MerchantRequests.Create(profile,product.getId(),
                "box",1,"synthetic",LocalDateTime.of(2024,12,30,9,15),null)).units();
        var input = new Intake(buy(null),null,reserve);
        var intakeKey = UUID.randomUUID();
        var receipt = stock.receive(intakeKey,input);
        assertThat(requests.get(reserve.get(0).requestUnitId()).stockUnitId()).isEqualTo(receipt.units().get(0).stockUnitId());
        var free = stock.receive(UUID.randomUUID(),new Intake(buy(null),null,null));
        assertThat(stock.trace(free.units().get(0).stockUnitId()).requests()).isEmpty();
        // Simulate removing just this deployment grant. Keep the same DB and real operation handlers.
        doReturn(false).when(config).stockEnabled(1000L);
        assertThat(flow.standaloneStockAllowed()).isFalse();
        assertThat(stock.receive(intakeKey,input)).isEqualTo(receipt);
        assertThat(purchases.buy(key,buy(null))).isEqualTo(batch);
        assertThatThrownBy(() -> purchases.buy(UUID.randomUUID(),buy(null))).hasMessage("PURCHASE_DISABLED");
        assertThatThrownBy(() -> stock.receive(UUID.randomUUID(),input)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> stock.assign(UUID.randomUUID(),new MerchantStock.Assign(free.units().get(0),profile,"test")))
                .isInstanceOf(ApiException.class);
        assertThat(db.sql("select count(*) from bb_purchase_batch where operation_id in (?,?)").params(key,intakeKey)
                .query(Integer.class).single()).isEqualTo(2);
    }

    @Test void scopeCannotAuthorizeOrderTripOrDifferentMerchant() {
        assertThatThrownBy(() -> purchases.buy(UUID.randomUUID(),buy(2000L))).hasMessage("PURCHASE_DISABLED");
        assertThatThrownBy(() -> flow.applyConfigured(new Pair(1000,2000))).isInstanceOf(ApiException.class);
        var order = new OrderHeader(UUID.randomUUID().toString(),null,2000L);
        order.setMerchantProfileId(profile);
        order.addLine(new OrderLine(product.getId(),"item",null,1,20));
        var saved = store.upsertOrder(order);
        db.sql("update bb_order_header set trip_id=null where id=?").param(saved.getId()).update();
        var change = new Change(new Target(saved.getId(),saved.getLines().get(0).getId(),
                saved.getOrderRevision(),0),List.of(),1,"short");
        assertThatThrownBy(() -> purchases.apply(UUID.randomUUID(),change)).hasMessage("error.order.versioned_pricing");
        var unit = purchases.buy(UUID.randomUUID(),buy(null)).units().get(0);
        login(2000);
        assertThat(flow.standaloneStockAllowed()).isFalse();
        assertThatThrownBy(() -> purchases.buy(UUID.randomUUID(),buy(null))).hasMessage("PURCHASE_DISABLED");
        assertThatThrownBy(() -> stock.receive(UUID.randomUUID(),new Intake(buy(null),null,null))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> stock.assign(UUID.randomUUID(),new MerchantStock.Assign(unit,null,"test")))
                .isInstanceOf(ApiException.class);
    }

    @Test void configuredSwitchAndHistoryIsolation() throws Exception {
        for(long id=9001;id<=9004;id++) trips.saveAndFlush(new Trip(id,1000L,"C3",
                LocalDate.now().plusDays(1),TripStatus.PUBLISHED,LocalDateTime.now()));
        var order = new OrderHeader(UUID.randomUUID().toString(),1001L,9002L);
        order.addLine(new OrderLine(product.getId(),"item",null,1,20));
        store.upsertOrder(order);
        db.sql("""
                insert into bb_shop_receipt(id,merchant_id,trip_id,image_digest,image_base64,file_name,currency,paid)
                values (?,1000,9003,'test','test','test','JPY',10)
                """).param(UUID.randomUUID()).update();
        db.sql("insert into bb_merchant_trip_admission(trip_id,merchant_id,mode,activated_at) values (9004,1000,'ACTIVE',current_timestamp)").update();
        config.applyMerchantRollout(flow).run(null);
        assertThat(flow.effectiveMode(9001)).isEqualTo(TripAdmission.Mode.ACTIVE);
        assertThat(flow.effectiveMode(9002)).isEqualTo(TripAdmission.Mode.LEGACY);
        assertThat(flow.review(9003).shopReceipts()).isOne();
        assertThat(flow.effectiveMode(9003)).isEqualTo(TripAdmission.Mode.LEGACY);
        assertThat(db.sql("select mode from bb_merchant_trip_admission where trip_id=9004")
                .query(String.class).single()).isEqualTo("READ_ONLY");
        assertThat(flow.review(9004).mode()).isEqualTo(TripAdmission.Mode.READ_ONLY);
        var key = UUID.randomUUID();
        var batch = purchases.buy(key,buy(9001L));
        flow.stop(9001);
        assertThat(flow.applyConfigured(new Pair(1000,9001))).contains(TripAdmission.Mode.READ_ONLY);
        assertThat(purchases.buy(key,buy(9001L))).isEqualTo(batch);
        assertThatThrownBy(() -> purchases.buy(UUID.randomUUID(),buy(9001L))).hasMessage("PURCHASE_DISABLED");
        var move = new MerchantStock.Move(9002L,profile,null,batch.units(),MerchantStock.Action.ADD,"test");
        assertThatThrownBy(() -> stock.move(UUID.randomUUID(),move)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> stock.assign(UUID.randomUUID(),new MerchantStock.Assign(batch.units().get(0),profile,"test")))
                .isInstanceOf(ApiException.class);
    }

    @Test void invalidConfigurationFailsClosed() {
        assertThatThrownBy(() -> new MerchantRollout("*","","")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MerchantRollout("","1000:1","1000:1")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MerchantRollout("","1000:0","")).isInstanceOf(IllegalArgumentException.class);
    }
}
