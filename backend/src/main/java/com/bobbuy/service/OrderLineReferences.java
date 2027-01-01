package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.model.OrderHeader;
import com.bobbuy.model.OrderLineRef;
import com.bobbuy.model.OrderLineRef.Key;
import com.bobbuy.model.OrderStatus;
import jakarta.persistence.EntityManager;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class OrderLineReferences {
    public record Reference(Key id, Key origin, UUID draftId, String draftLineId) {}

    private final MerchantWorkScope scope;
    private final EntityManager entities;

    public OrderLineReferences(MerchantWorkScope scope, EntityManager entities) {
        this.scope = scope;
        this.entities = entities;
    }

    /** After saveAndFlush in the draft transaction. The caller owns draft authorization and revision. */
    public void registerDraft(long orderId, UUID draftId, Map<Long, String> draftLines) {
        long merchant = scope.lockForEdit(orderId).merchantId();
        Set<Long> ids = liveLines(entities.find(OrderHeader.class, orderId));
        if (draftId == null || draftLines == null || ids.isEmpty() || !ids.equals(draftLines.keySet())
                || draftLines.values().stream().anyMatch(s -> s == null || s.isBlank() || s.length() > 128)
                || new HashSet<>(draftLines.values()).size() != ids.size()) {
            throw invalid("草稿行与订单行必须一一对应");
        }
        var existing = rows(orderId);
        if (!existing.isEmpty()) {
            verify(existing, merchant, ids);
            for (long id : ids) {
                var ref = existing.get(id);
                if (!ref.id().equals(ref.origin()) || !draftId.equals(ref.draftId())
                        || !draftLines.get(id).equals(ref.draftLineId())) throw invalid("订单行来源冲突");
            }
            return;
        }
        for (long id : ids) {
            Key key = new Key(orderId, id);
            entities.persist(new OrderLineRef(key, merchant, key, draftId, draftLines.get(id)));
        }
        entities.flush();
    }

    /** Single-order allocation. Keep the transaction and locks through the allocation insert. */
    public Reference requireActive(long orderId, long lineId) {
        long merchant = scope.lockForEdit(orderId).merchantId();
        var ids = liveLines(entities.find(OrderHeader.class, orderId));
        var refs = rows(orderId);
        verify(refs, merchant, ids);
        if (!ids.contains(lineId)) throw invalid("订单行已停用或不存在");
        var ref = refs.get(lineId);
        return new Reference(ref.id(), ref.origin(), ref.draftId(), ref.draftLineId());
    }

    void checkReplacement(OrderHeader order) {
        if (!rows(order.getId()).isEmpty()) lineIds(order);
    }

    void checkDeletion(long orderId) {
        if (!rows(orderId).isEmpty()) throw invalid("已有行引用的订单不可物理删除");
    }

    // Existing writers already own their locks. Never acquire another trip lock here.
    void afterWrite(OrderHeader order) {
        var refs = rows(order.getId());
        if (refs.isEmpty()) return;
        long merchant = scope.order(order.getId()).merchantId();
        checkOwner(refs, merchant);
        Set<Long> ids = order.getStatus() == OrderStatus.CANCELLED ? Set.of() : lineIds(order);
        for (long id : ids) {
            var ref = refs.get(id);
            if (ref == null) {
                var key = new Key(order.getId(), id);
                entities.persist(new OrderLineRef(key, merchant, key, null, null));
            } else if (ref.inactive()) throw invalid("不可复用已停用行 ID");
        }
        refs.forEach((id, ref) -> { if (!ids.contains(id)) ref.deactivate(); });
    }

    void afterSplit(OrderHeader source, OrderHeader target, Map<Long, Long> parentIds) {
        var refs = rows(source.getId());
        if (refs.isEmpty()) return;
        long merchant = scope.order(source.getId()).merchantId();
        if (merchant != scope.order(target.getId()).merchantId()) throw invalid("拆单商家不一致");
        var remaining = lineIds(source);
        var original = new HashSet<>(remaining);
        original.addAll(parentIds.values());
        verify(refs, merchant, original);
        if (!lineIds(target).equals(parentIds.keySet())) throw invalid("拆行映射不完整");
        parentIds.forEach((id, parent) -> {
            var ref = refs.get(parent);
            entities.persist(new OrderLineRef(new Key(target.getId(), id), merchant,
                    ref.origin(), ref.draftId(), ref.draftLineId()));
            if (!remaining.contains(parent)) ref.deactivate();
        });
    }

    private Map<Long, OrderLineRef> rows(long orderId) {
        var result = new HashMap<Long, OrderLineRef>();
        entities.createQuery("select r from OrderLineRef r where r.id.orderId = :id", OrderLineRef.class)
                .setParameter("id", orderId).getResultList().forEach(r -> result.put(r.id().lineId(), r));
        return result;
    }

    private void verify(Map<Long, OrderLineRef> refs, long merchant, Set<Long> ids) {
        checkOwner(refs, merchant);
        Set<Long> active = new HashSet<>();
        refs.forEach((id, ref) -> { if (!ref.inactive()) active.add(id); });
        if (!active.equals(ids)) throw invalid("有效引用与订单行不一致");
    }

    private void checkOwner(Map<Long, OrderLineRef> refs, long merchant) {
        if (refs.values().stream().anyMatch(r -> r.merchantId() != merchant))
            throw new ApiException(ErrorCode.FORBIDDEN, "error.merchant.customer_scope");
    }

    private Set<Long> liveLines(OrderHeader order) {
        if (order.getStatus() == OrderStatus.CANCELLED || order.getStatus() == OrderStatus.SETTLED || order.isHeld())
            throw invalid("订单已冻结");
        return lineIds(order);
    }

    private Set<Long> lineIds(OrderHeader order) {
        Set<Long> ids = new LinkedHashSet<>();
        if (order.getLines() == null) throw invalid("订单缺少行列表");
        for (var line : order.getLines()) {
            if (line == null || line.getId() == null || line.getId() <= 0) throw invalid("订单行缺少有效 ID");
            if (!ids.add(line.getId())) throw invalid("重复订单行 ID " + line.getId());
            if (line.getHeaderId() != null && !line.getHeaderId().equals(order.getId()))
                throw invalid("订单行归属不一致");
        }
        return ids;
    }

    private ApiException invalid(String reason) { return new ApiException(ErrorCode.INVALID_REQUEST, reason); }
}
