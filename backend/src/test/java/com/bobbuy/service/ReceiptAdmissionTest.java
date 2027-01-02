package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import com.bobbuy.api.MobileReceiptController;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.service.MerchantReceipts.*;
import com.bobbuy.service.MerchantReceipts.Conflict;
import com.bobbuy.service.MerchantPurchases.*;
import com.bobbuy.repository.ProductRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.jdbc.Sql;

@SpringBootTest(classes=com.bobbuy.api.BobbuyApplication.class, properties={
    "spring.datasource.url=jdbc:h2:mem:d2_admission;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "bobbuy.seed.force-reset-on-invoke=false","bobbuy.rollout.stock-merchants=1000"})
@Sql({"/db/migration/V66__merchant_trip_order_workflows.sql", "/db/migration/V68__merchant_customer_profiles.sql",
      "/db/migration/V69__trip_customers.sql", "/db/migration/V70__trip_visibility.sql",
      "/db/migration/V71__merchant_operation_receipt.sql", "/db/migration/V72__order_line_ref.sql",
      "/db/migration/V73__merchant_multi_draft.sql", "/db/migration/V74__draft_order_snapshot.sql",
      "/db/migration/V77__merchant_purchase.sql", "/db/migration/V82__merchant_receipts.sql",
      "/db/migration/V85__merchant_trip_admission.sql"})
class ReceiptAdmissionTest {
    @Autowired MerchantReceipts receipts;
    @Autowired MerchantPurchases purchases;
    @Autowired BobbuyStore store;
    @Autowired ProductRepository products;
    @Autowired MobileReceiptController mobile;
    @Autowired TripAdmission flow;
    @MockBean TripAdmission.SyntheticPermit permit;
    @Autowired MerchantReceipts.Admission gate;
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
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private Upload photo(Long source) {
        return new Upload(new Ticket(source,"A","Store",TIME,"JPY",yen(400)),
                "photo.jpg","data:image/jpeg;base64,/9j/" + Base64.getEncoder().encodeToString(
                        ("fixture-"+trip).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private void activate() {
        when(permit.includes(1000,trip)).thenReturn(true);
        flow.activate(trip);
        assertThat(mobile.enabled(trip).getData()).isTrue();
    }

    @Test void onlyConvertedAndPermittedTripsCanWrite() {
        when(permit.includes(1000,trip)).thenReturn(true);
        assertThat(mobile.enabled(trip).getData()).isFalse();
        assertThatThrownBy(() -> mobile.upload(trip,key(),photo(trip))).isInstanceOf(Conflict.class);
        activate();
        when(permit.includes(1000,trip)).thenReturn(false);
        assertThat(mobile.enabled(trip).getData()).isFalse();
        assertThatThrownBy(() -> mobile.upload(trip,key(),photo(trip))).isInstanceOf(Conflict.class);
        assertThat(receipts.upload(key(),photo(null)).reused()).isFalse();
        login(2000);
        assertThat(gate.allowed(1000,null)).isFalse();
        assertThatThrownBy(() -> receipts.upload(key(),photo(null))).isInstanceOf(Conflict.class);
        assertThatThrownBy(() -> mobile.enabled(trip)).isInstanceOf(ApiException.class);
    }

    @Test void stopDuringRecognitionRejectsLateCandidate() {
        activate();
        var id = mobile.upload(trip,key(),photo(trip)).getData().receiptId();
        when(ocr.recognize(anyString(),anyString(),anyList())).thenAnswer(invocation -> {
            flow.stop(trip);
            return Map.of("receiptItems",List.of());
        });
        assertThatThrownBy(() -> mobile.recognize(trip,key(),id)).isInstanceOf(Conflict.class);
        assertThat(receipts.candidates(id)).isEmpty();
    }

    @Test void purchaseToNetAndReplayAfterStop() {
        activate();
        purchases.buy(key(),new Purchase(trip,TIME,List.of(
                new PurchaseLine(box,List.of(new Piece(yen(420),null))))));
        var stock = mobile.workspace(trip).getData().units().get(0).stock();
        UUID upload = key(), scan = key(), save = key();
        var input = photo(trip);
        var saved = mobile.upload(trip,upload,input).getData();
        UUID id = saved.receiptId();
        when(ocr.recognize(anyString(),anyString(),anyList())).thenReturn(Map.of("receiptItems",List.of()));
        var candidate = mobile.recognize(trip,scan,id).getData();
        var share = new Share(stock.purchaseLineId(),stock.unit(),yen(400),yen(20));
        var line = new Line(key(),"box",box,1,null,yen(420),yen(20),false,List.of(share));
        var review = new Review(id,0,List.of(line),Set.of());
        var result = mobile.confirm(trip,save,review).getData();
        assertThat(result.reconciled()).isTrue();
        flow.stop(trip);
        assertThat(mobile.enabled(trip).getData()).isFalse();
        assertThat(mobile.upload(trip,upload,input).getData()).isEqualTo(saved);
        assertThat(mobile.recognize(trip,scan,id).getData()).isEqualTo(candidate);
        assertThat(mobile.confirm(trip,save,review).getData()).isEqualTo(result);
        assertThat(mobile.result(trip,"confirm",save).getData().equals(result)).isTrue();
        assertThatThrownBy(() -> mobile.confirm(trip,save,new Review(id,1,List.of(line),Set.of())))
                .isInstanceOf(MerchantOperations.Conflict.class);
        assertThatThrownBy(() -> mobile.confirm(trip,key(),review)).isInstanceOf(Conflict.class);
        assertThatThrownBy(() -> mobile.recognize(trip,key(),id)).isInstanceOf(Conflict.class);
        assertThatThrownBy(() -> mobile.upload(trip,key(),input)).isInstanceOf(Conflict.class);
        assertThat(receipts.verified(stock.unit().stockUnitId()).orElseThrow().net()).isEqualByComparingTo("400");
        login(2000);
        assertThatThrownBy(() -> mobile.confirm(trip,save,review)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> mobile.result(trip,"confirm",save)).isInstanceOf(ApiException.class);
    }
}
