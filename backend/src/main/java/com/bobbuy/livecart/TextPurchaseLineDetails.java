package com.bobbuy.livecart;

import com.bobbuy.repository.ProductRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public final class TextPurchaseLineDetails implements LiveCartLineDetails {
    private final JdbcClient db;
    private final ProductRepository products;

    public TextPurchaseLineDetails(JdbcClient db, ProductRepository products) {
        this.db = db;
        this.products = products;
    }

    @Override
    public void read(ResultSet row, LiveCartModels.Line line) throws SQLException {
        if (!has(row, "original_request")) return;
        String original = row.getString("original_request");
        line.put("originalRequest", original);
        line.put("originalSubmission", row.getString("original_submission"));
        line.put("requestedName", row.getString("requested_name"));
        line.put("requestedUnit", row.getString("requested_unit"));
        line.put("requestConstraints", row.getString("request_constraints"));
        if (has(row, "quantity_confirmed")) line.put("quantityConfirmed", row.getBoolean("quantity_confirmed"));
        Object batch = row.getObject("request_batch_id");
        if (batch != null) line.put("requestBatchId", batch.toString());
        if (has(row, "resolution")) {
            String resolution = row.getString("resolution");
            line.put("temporary", "TEMPORARY".equals(resolution));
            line.put("dismissed", "NONE".equals(resolution));
        }
        if (original == null) return;
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (String productId : db.sql("select product_id from bb_live_cart_line_candidate where line_id=? order by position").param(line.id).query(String.class).list()) {
            products.findById(productId).ifPresent(product -> {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("productId", productId);
                value.put("name", product.getName() == null ? Map.of() : product.getName());
                value.put("itemNumber", product.getItemNumber());
                candidates.add(value);
            });
        }
        if (!candidates.isEmpty()) line.put("candidates", candidates);
    }

    private static boolean has(ResultSet row, String column) throws SQLException {
        var meta = row.getMetaData();
        for (int index = 1; index <= meta.getColumnCount(); index++) {
            if (column.equalsIgnoreCase(meta.getColumnLabel(index)) || column.equalsIgnoreCase(meta.getColumnName(index))) return true;
        }
        return false;
    }
}
