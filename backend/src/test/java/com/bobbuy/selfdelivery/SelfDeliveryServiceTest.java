package com.bobbuy.selfdelivery;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.model.*;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.repository.SelfDeliveryAreas;
import com.bobbuy.repository.TripRepository;
import com.bobbuy.selfdelivery.DeliveryFacts.Evidence;
import com.bobbuy.selfdelivery.DeliveryFacts.Mode;
import com.bobbuy.selfdelivery.SelfDeliveryService.Check;
import java.time.LocalDateTime;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SelfDeliveryServiceTest {
    private final TripRepository trips = mock(TripRepository.class);
    private final OrderHeaderRepository orders = mock(OrderHeaderRepository.class);
    private final SelfDeliveryAreas areas = mock(SelfDeliveryAreas.class);
    private final DeliveryFacts source = mock(DeliveryFacts.class);
    private final SelfDeliveryService service = new SelfDeliveryService(trips, orders, areas, Optional.of(source));
    private final Trip trip = new Trip();

    @BeforeEach void merchant() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("agent-7", "", "ROLE_AGENT"));
        trip.setAgentId(7L);
        trip.setDeliveryArea("JP-13101");
        when(trips.findById(8L)).thenReturn(Optional.of(trip));
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private OrderHeader order(long id) {
        var o = new OrderHeader();
        o.setId(id);
        o.setCustomerId(22L);
        o.setTripId(8L);
        o.setBusinessId("O" + id);
        return o;
    }

    @Test void combinesOrdersSplitsOneOrderAndSeparatesCustomers() {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        var other = order(3);
        other.setMerchantProfileId(UUID.randomUUID());
        when(orders.findByTripIdOrderByCreatedAtAscIdAsc(8L)).thenReturn(List.of(order(1), order(2), other));
        when(source.read(7, 8, Set.of(1L, 2L, 3L))).thenReturn(Map.of(
                1L, new Evidence(Mode.DELIVERY, List.of(first)),
                2L, new Evidence(Mode.DELIVERY, List.of(second, first, first)),
                3L, new Evidence(Mode.DELIVERY, List.of(first))));
        var result = service.overview(8);
        var rows = result.orders();
        assertThat(rows.get(0).deliveryIds()).containsExactly("7:account:22:" + first);
        assertThat(rows.get(1).deliveryIds()).containsExactlyInAnyOrder("7:account:22:" + first, "7:account:22:" + second);
        assertThat(result.deliveryIds()).hasSize(3);
    }

    @Test void noVisitForPickupHoldOrUnknownAndExcludesCancelled() {
        var held = order(2);
        held.hold(LocalDateTime.now());
        var cancelled = order(4);
        cancelled.setStatus(OrderStatus.CANCELLED);
        when(orders.findByTripIdOrderByCreatedAtAscIdAsc(8L)).thenReturn(List.of(order(1), held, order(3), cancelled));
        when(source.read(7, 8, Set.of(1L, 3L))).thenReturn(Map.of(1L, new Evidence(Mode.PICKUP, List.of())));
        var result = service.overview(8);
        assertThat(result.orders()).extracting(SelfDeliveryService.Row::mode)
                .containsExactly(Mode.PICKUP, Mode.HELD, Mode.UNKNOWN);
        assertThat(result.deliveryIds()).isEmpty();
        assertThatThrownBy(() -> new Evidence(Mode.PICKUP, List.of(UUID.randomUUID())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void snapshotOnlyAndNoSyntheticVisitsForLegacyDeliveredOrders() {
        var list = List.of(order(1), order(2), order(3), order(4));
        list.get(0).setDeliveryStatus(DeliveryStatus.DELIVERED);
        for (int i = 0; i < 3; i++) {
            list.get(i).setDeliverySnapshot(new OrderDeliverySnapshot(1, "A", "private", "Japan",
                    "千代田区", "旧住所 201", null, i == 0 ? "JP-13101" : i == 1 ? "JP-13102" : null));
        }
        when(orders.findByTripIdOrderByCreatedAtAscIdAsc(8L)).thenReturn(list);
        var area = mock(GeographicArea.class);
        when(area.getName()).thenReturn("千代田区");
        when(area.getCode()).thenReturn("JP-13101");
        when(areas.findByNameInAndLevelOrderByCodeAsc(Set.of("千代田区"), 3)).thenReturn(List.of(area));
        var response = new SelfDeliveryController(new SelfDeliveryService(trips, orders, areas, Optional.empty())).overview(8);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        var rows = response.getBody().getData().orders();
        assertThat(rows).extracting(SelfDeliveryService.Row::check)
                .containsExactly(Check.MATCHED, Check.CHECK_AREA, Check.CHECK_AREA, Check.MISSING_ADDRESS);
        assertThat(rows).extracting(SelfDeliveryService.Row::areaCode).containsExactly("JP-13101", null, null, null);
        assertThat(rows.get(1).address().snapshotAreaCode()).isEqualTo("JP-13102");
        assertThat(rows.get(0).address().addressLine()).isEqualTo("旧住所 201");
        assertThat(rows.get(2).candidates()).containsExactly("JP-13101");
        assertThat(rows.get(0).mode()).isEqualTo(Mode.UNKNOWN);
        assertThat(rows.get(0).deliveryIds()).isEmpty();
    }

    @Test void rejectsOtherMerchantDeletedTripAndNoIdentityBeforeReadingOrders() {
        trip.setAgentId(9L);
        assertThatThrownBy(() -> service.overview(8)).isInstanceOf(ApiException.class);
        trip.setAgentId(7L);
        trip.setDeletedAt(LocalDateTime.now());
        assertThatThrownBy(() -> service.overview(8)).isInstanceOf(ApiException.class);
        trip.setDeletedAt(null);
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> service.overview(8)).isInstanceOf(ApiException.class);
        verifyNoInteractions(orders, source, areas);
    }
}
