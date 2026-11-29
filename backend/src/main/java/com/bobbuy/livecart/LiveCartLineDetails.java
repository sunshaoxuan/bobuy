package com.bobbuy.livecart;

import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Optional reader for columns added by a later cart migration.
 * The catalog cart leaves unknown columns unread.
 */
public interface LiveCartLineDetails {
    /** True when this reader understands columns beyond the catalog cart. */
    default boolean extension() {
        return true;
    }

    void read(ResultSet row, LiveCartModels.Line line) throws SQLException;
}
