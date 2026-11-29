package com.bobbuy.livecart;

import java.sql.ResultSet;
import java.sql.SQLException;
import org.springframework.stereotype.Component;

@Component
final class CatalogOnlyLineDetails implements LiveCartLineDetails {
    @Override
    public boolean extension() {
        return false;
    }

    @Override
    public void read(ResultSet row, LiveCartModels.Line line) throws SQLException {
        // Catalog rows have no extra columns.
    }
}
