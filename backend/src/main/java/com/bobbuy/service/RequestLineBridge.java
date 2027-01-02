package com.bobbuy.service;

import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.OrderLine;
import com.bobbuy.model.OrderLineRef.Key;
import com.bobbuy.model.OrderStatus;
import com.bobbuy.service.MerchantRequests.*;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/** Internal only. No order writer is registered by B4. */
@Service
public class RequestLineBridge {
    public record Withdraw(Key source, long orderRevision, int quantity, String evidence, LocalDateTime requestedAt) {}

    public interface Writer {
        // Under the order lock, count allocations NOT already represented in purchasedQuantity,
        // including existing request links. Reject ambiguous overlap or unavailable allocation data.
        int additionalReserved(Key source);
        // Enforce payment, review and billing guards, reprice and flush through the order owner.
        void removeUnbought(Withdraw input);
    }

    private final MerchantWorkScope scopes;
    private final MerchantOperations operations;
    private final OrderLineReferences references;
    private final EntityManager entities;
    private final MerchantRequests requests;

    public RequestLineBridge(MerchantWorkScope scopes, MerchantOperations operations, OrderLineReferences references,
                             EntityManager entities, MerchantRequests requests) {
        this.scopes = scopes;
        this.operations = operations;
        this.references = references;
        this.entities = entities;
        this.requests = requests;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Receipt withdraw(UUID key, Withdraw input, Writer writer) {
        long owner = scopes.merchant().merchantId();
        return operations.execute(MerchantRequests.WITHDRAW,key,input,() -> {
            Key source = input.source();
            references.requireActive(source.orderId(),source.lineId());
            OrderHeader order = entities.find(OrderHeader.class,source.orderId());
            var profile = order.getMerchantProfileId();
            if (profile == null || !Objects.equals(order.getOrderRevision(),input.orderRevision())
                    || (order.getStatus() != OrderStatus.NEW && order.getStatus() != OrderStatus.CONFIRMED))
                throw new Conflict(source);
            OrderLine line = find(order,source);
            int purchased = line.getPurchasedQuantity();
            int reserved = writer.additionalReserved(source);
            if (line.isPickingConfirmed() || purchased < 0 || reserved < 0 || input.quantity() < 1
                    || (long) purchased + reserved + input.quantity() > line.getQuantity()
                    || line.getSkuId() == null || line.getSkuId().isBlank()) throw new Conflict(source);
            int remaining = line.getQuantity() - input.quantity();
            var create = new Create(profile,line.getSkuId(),line.getSaleUnit(),input.quantity(),
                input.evidence(),input.requestedAt(),null);
            writer.removeUnbought(input);
            entities.flush();
            entities.refresh(order);
            OrderLine after = find(order,source);
            if (order.getStatus()==OrderStatus.CANCELLED) {
                if (remaining!=0 || after==null || order.getLines().size()!=1 || after.getQuantity()!=input.quantity()
                        || !entities.find(com.bobbuy.model.OrderLineRef.class,source).inactive()) throw new Conflict(source);
                after=null;
            }
            if (order.getOrderRevision() <= input.orderRevision() || !profile.equals(order.getMerchantProfileId())
                    || (remaining == 0 ? after != null : after == null || after.getQuantity() != remaining
                        || after.getPurchasedQuantity() != purchased || !create.productId().equals(after.getSkuId())
                        || !Objects.equals(create.saleUnit(),after.getSaleUnit()))) throw new Conflict(source);
            return requests.insert(owner,key,create,input.requestedAt(),source);
        },requests::authorize);
    }

    private OrderLine find(OrderHeader order, Key source) {
        return order.getLines().stream().filter(l -> Objects.equals(l.getId(),source.lineId())).findFirst().orElse(null);
    }
}
