package com.bobbuy.service;

import com.bobbuy.api.response.ApiException;
import com.bobbuy.api.response.ErrorCode;
import com.bobbuy.security.MerchantScope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantOperations {
    // Use stable request records and minimal result references. Never store the request itself.
    public record Operation<I,R>(String name, Class<R> resultType) {}
    public static final Operation<MerchantOrderDrafts.Create, MerchantOrderDrafts.Draft> SAVE_DRAFT =
        new Operation<>("save-draft", MerchantOrderDrafts.Draft.class);
    public static class Conflict extends RuntimeException {}
    private record Receipt(long actor, String digest, String result) {}

    private final JdbcClient db;
    private final ObjectMapper json;

    private final TripAdmission trips;

    public MerchantOperations(JdbcClient db, ObjectMapper json, TripAdmission trips) {
        this.trips = trips;
        this.db = db;
        this.json = json.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }

    private long agent() {
        // The current AGENT principal owns its merchant scope.
        Long id = MerchantScope.current();
        if (id == null) throw new ApiException(ErrorCode.FORBIDDEN, "error.merchant.customer_scope");
        return id;
    }

    @Transactional
    public <I,R> R execute(Operation<I,R> type, UUID id, I input, Supplier<R> write, Consumer<R> authorize) {
        long merchant = agent();
        String digest;
        try {
            digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(input)));
        } catch (NoSuchAlgorithmException | JsonProcessingException ex) {
            throw new IllegalStateException("Cannot fingerprint operation");
        }
        // A competing insert waits for commit or rollback before deciding who executes.
        int inserted = db.sql("""
            insert into bb_merchant_operation_receipt
            (merchant_id, operation_type, operation_id, actor_id, request_digest)
            values (?,?,?,?,?) on conflict do nothing
            """).params(merchant, type.name(), id, merchant, digest).update();
        if (inserted == 0) return read(type, id, digest, authorize);
        if (input instanceof MerchantStock.Intake intake) trips.requireCustody(merchant, intake.existing());
        if (input instanceof MerchantStock.Assign assign && assign.unit() != null)
            trips.requireCustody(merchant, java.util.List.of(assign.unit()));
        if (input instanceof MerchantStock.Move move) trips.lockMoveSources(merchant, move);
        if (input instanceof MerchantPurchases.Change change) trips.lockAllocationSources(merchant, change);
        R result = java.util.Objects.requireNonNull(write.get());
        try {
            int updated = db.sql("""
                update bb_merchant_operation_receipt set result_json=?
                where merchant_id=? and operation_type=? and operation_id=?
                """).params(json.writeValueAsString(result), merchant, type.name(), id).update();
            if (updated != 1) throw new IllegalStateException("Missing operation receipt");
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot record operation");
        }
        return result;
    }

    @Transactional(readOnly = true)
    public <R> R result(Operation<?,R> type, UUID id, Consumer<R> authorize) {
        return read(type, id, null, authorize);
    }

    private <R> R read(Operation<?,R> type, UUID id, String digest, Consumer<R> authorize) {
        long merchant = agent();
        Receipt receipt = db.sql("""
            select actor_id, request_digest, result_json from bb_merchant_operation_receipt
            where merchant_id=? and operation_type=? and operation_id=? and result_json is not null
            """).params(merchant, type.name(), id)
            .query((row, n) -> new Receipt(row.getLong(1), row.getString(2), row.getString(3)))
            .optional().orElseThrow(() -> new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "error.common.not_found"));
        if (receipt.actor() != merchant) throw new ApiException(ErrorCode.FORBIDDEN, "error.merchant.customer_scope");
        try {
            R result = json.readValue(receipt.result(), type.resultType());
            authorize.accept(result);
            if (digest != null && !digest.equals(receipt.digest())) throw new Conflict();
            return result;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unreadable operation receipt");
        }
    }
}
