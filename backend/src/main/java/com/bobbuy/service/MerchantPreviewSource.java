package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.repository.OrderHeaderRepository;
import com.bobbuy.security.CustomerIdentityResolver;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantPreviewSource {
    record Message(Long id, String text) {}
    record Snapshot(long merchant, OrderHeader order, List<Message> messages) {}
    private final MerchantWorkScope scope;
    private final OrderHeaderRepository orders;
    private final JdbcClient db;
    private final ChatAuthorizationService chat;
    private final CustomerIdentityResolver identities;

    public MerchantPreviewSource(MerchantWorkScope scope, OrderHeaderRepository orders, JdbcClient db,
                                 ChatAuthorizationService chat, CustomerIdentityResolver identities) {
        this.scope = scope;
        this.orders = orders;
        this.db = db;
        this.chat = chat;
        this.identities = identities;
    }

    // Read message bodies only after authorizing their routing fields in the same snapshot.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot read(MerchantPreview.Request request) {
        var customer = scope.profile(request.profileId());
        if (request.tripId() != null) scope.legacyTrip(request.tripId());
        if (request.orderId() == null && request.messageIds() == null)
            return new Snapshot(customer.merchantId(), null, List.of(new Message(null, request.text())));

        Long account = db.sql("""
            select account_id from bb_merchant_customer_profile where merchant_id=? and id=?
            """).params(customer.merchantId(), customer.profileId()).query(Long.class).optional().orElse(null);
        OrderHeader target = request.orderId() == null ? null : checkedOrder(request.orderId(), customer, account);
        if (target != null && !Objects.equals(target.getTripId(), request.tripId())) throw forbidden();
        if (request.messageIds() == null)
            return new Snapshot(customer.merchantId(), target, List.of(new Message(null, request.text())));
        if (account == null || account == customer.merchantId()) throw forbidden();

        var messages = new ArrayList<Message>();
        for (Long id : new TreeSet<>(request.messageIds())) {
            var route = db.sql("""
                select order_id,trip_id,sender_id,recipient_id from bb_chat_message
                where id=? and type='TEXT' and sender_id in (?,?)
                """).params(id, account.toString(), "CUST-" + account)
                .query((rs,i) -> new Route(rs.getObject(1,Long.class), rs.getObject(2,Long.class),
                    rs.getString(3),rs.getString(4))).optional().orElseThrow(this::forbidden);
            authorize(route, request, customer, account);
            String body = db.sql("select content from bb_chat_message where id=?").param(id)
                .query(String.class).optional().orElseThrow(this::forbidden);
            messages.add(new Message(id, body));
        }
        return new Snapshot(customer.merchantId(), target, messages);
    }

    private record Route(Long order, Long trip, String sender, String recipient) {}

    private void authorize(Route route, MerchantPreview.Request request,
                           MerchantWorkScope.Scope customer, Long account) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        Long trip = route.trip();
        if (route.order() != null) {
            var order = checkedOrder(route.order(), customer, account);
            if (order.getTripId() == null || trip != null && !trip.equals(order.getTripId())
                    || request.orderId() != null && !request.orderId().equals(route.order())) throw forbidden();
            trip = order.getTripId();
            chat.authorizeOrderAccess(auth, route.order());
        } else if (trip != null) {
            scope.legacyTrip(trip);
            chat.authorizeTripAccess(auth, trip);
        } else {
            if (identities.resolveCustomerId(route.recipient()).filter(id -> id == customer.merchantId()).isEmpty())
                throw forbidden();
            chat.authorizePrivateAccess(auth, route.sender(), route.recipient());
            return;
        }
        if ((request.tripId() != null || request.orderId() != null) && !Objects.equals(request.tripId(),trip)) throw forbidden();
    }

    private OrderHeader checkedOrder(long id, MerchantWorkScope.Scope customer, Long account) {
        var owner = scope.order(id);
        var order = orders.findById(id).orElseThrow(this::forbidden);
        if (owner.merchantId() != customer.merchantId()
            || (owner.profileId() == null ? account == null : !owner.profileId().equals(customer.profileId()))
            || order.getCustomerId() != null && !order.getCustomerId().equals(account)
            || owner.profileId() == null && order.getCustomerId() == null) throw forbidden();
        return order;
    }

    private ApiException forbidden() {
        return new ApiException(ErrorCode.FORBIDDEN, "error.merchant.customer_scope");
    }
}
