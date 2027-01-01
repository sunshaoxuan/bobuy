package com.bobbuy.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.Trip;
import com.bobbuy.model.TripStatus;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.TripRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class MerchantWorkScopeTest {
    private final TripRepository trips = mock(TripRepository.class);
    private final OrderHeaderRepository orders = mock(OrderHeaderRepository.class);
    private final OrderWriteCoordinator writers = mock(OrderWriteCoordinator.class);
    private final OrderHeader order = new OrderHeader("source", 123L, null);
    private final UUID profile = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private MerchantWorkScope scopes;

    @BeforeEach
    void setup() {
        var db = JdbcClient.create(new DriverManagerDataSource(
                "jdbc:h2:mem:" + profile + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1"));
        db.sql("create table bb_merchant_customer_profile(id uuid primary key, merchant_id bigint not null)").update();
        db.sql("insert into bb_merchant_customer_profile values (?,1),(?,2)").params(profile, other).update();
        scopes = new MerchantWorkScope(db, trips, orders, writers);
        login("ROLE_AGENT");
        order.setId(5L);
        when(orders.findById(5L)).thenReturn(Optional.of(order));
    }

    private void login(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "1", null, List.of(new SimpleGrantedAuthority(role))));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void anchor(Long current, Long source) {
        var anchor = mock(OrderHeaderRepository.Anchor.class);
        when(anchor.getTripId()).thenReturn(current);
        when(anchor.getHeldFromTripId()).thenReturn(source);
        when(orders.anchor(5L)).thenReturn(Optional.of(anchor));
        when(writers.order(5L)).thenReturn(order);
    }

    private Trip trip(long id, long merchant, TripStatus status) {
        var trip = new Trip(id, merchant, "area", LocalDate.now().minusDays(1), status, LocalDateTime.now());
        when(trips.findById(id)).thenReturn(Optional.of(trip));
        when(writers.trip(id)).thenReturn(trip);
        return trip;
    }

    private void forbidden(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void requiresAuthenticatedAgent() {
        SecurityContextHolder.clearContext();
        forbidden(scopes::merchant);
        login("ROLE_CUSTOMER");
        forbidden(() -> scopes.profile(profile));
        forbidden(() -> scopes.lockForEdit(5));
        verifyNoInteractions(writers);
    }

    @Test
    void workAndProfileOrderNeedNoTrip() {
        assertThat(scopes.merchant()).isEqualTo(new MerchantWorkScope.Scope(1, null, null, null, null));
        assertThat(scopes.profile(profile).tripId()).isNull();
        order.setMerchantProfileId(profile);
        anchor(null, null);
        assertThat(scopes.lockForEdit(5)).isEqualTo(new MerchantWorkScope.Scope(1, profile, 5L, null, null));
        verifyNoInteractions(trips);
        verify(writers, never()).trip(any());
    }

    @Test
    void accountAloneMissingProfileAndConflictingOwnersFailClosed() {
        anchor(null, null);
        forbidden(() -> scopes.lockForEdit(5));
        order.setMerchantProfileId(UUID.randomUUID());
        forbidden(() -> scopes.lockForEdit(5));
        forbidden(() -> scopes.profile(other));
        order.setMerchantProfileId(other);
        order.setTripId(8L);
        trip(8, 1, TripStatus.IN_PROGRESS);
        anchor(8L, null);
        forbidden(() -> scopes.lockForEdit(5));
        order.setMerchantProfileId(profile);
        order.rememberSourceTrip(7L);
        trip(7, 2, TripStatus.IN_PROGRESS);
        anchor(8L, 7L);
        forbidden(() -> scopes.lockForEdit(5));
        forbidden(() -> scopes.legacyTrip(7));
        forbidden(() -> scopes.lockForPlacement(7));
    }

    @ParameterizedTest
    @EnumSource(value = TripStatus.class, names = {"COMPLETED", "SETTLED", "CANCELLED"})
    void frozenTripReadableButCannotEditOrPlace(TripStatus status) {
        trip(8, 1, status);
        order.setTripId(8L);
        anchor(8L, null);
        assertThat(scopes.order(5).tripId()).isEqualTo(8L);
        assertThat(scopes.legacyTrip(8).merchantId()).isEqualTo(1);
        assertThatThrownBy(() -> scopes.lockForEdit(5)).hasMessage("error.trip.settlement_frozen");
        assertThatThrownBy(() -> scopes.lockForPlacement(8)).hasMessage("error.trip.settlement_frozen");
    }

    @Test
    void legacyPlacementRespectsDateStatusAndDeletion() {
        Trip trip = trip(8, 1, TripStatus.PUBLISHED);
        assertThatThrownBy(() -> scopes.lockForPlacement(8)).hasMessage("error.merchant.draft_invalid");
        trip.setStatus(TripStatus.IN_PROGRESS);
        assertThat(scopes.lockForPlacement(8).tripId()).isEqualTo(8L);
        trip.setDeletedAt(LocalDateTime.now());
        assertThatThrownBy(() -> scopes.lockForPlacement(8)).hasMessage("error.trip.settlement_frozen");
    }

    @Test
    void historicalSourceNeverBecomesCurrentTrip() {
        order.rememberSourceTrip(7L);
        trip(7, 1, TripStatus.COMPLETED);
        anchor(null, 7L);
        assertThat(scopes.order(5)).isEqualTo(new MerchantWorkScope.Scope(1, null, 5L, null, 7L));
        assertThatThrownBy(() -> scopes.lockForEdit(5)).hasMessage("error.trip.settlement_frozen");
        order.setTripId(8L);
        trip(8, 1, TripStatus.IN_PROGRESS);
        anchor(8L, 7L);
        assertThat(scopes.lockForEdit(5)).isEqualTo(new MerchantWorkScope.Scope(1, null, 5L, 8L, 7L));
        var sequence = inOrder(writers);
        sequence.verify(writers).trips(Arrays.asList(8L, 7L));
        sequence.verify(writers).order(5L);
    }

    @Test
    void rejectsChangedAnchorAfterLock() {
        anchor(8L, null);
        assertThatThrownBy(() -> scopes.lockForEdit(5)).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        order.setTripId(8L);
        order.rememberSourceTrip(7L);
        assertThatThrownBy(() -> scopes.lockForEdit(5)).isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }
}
