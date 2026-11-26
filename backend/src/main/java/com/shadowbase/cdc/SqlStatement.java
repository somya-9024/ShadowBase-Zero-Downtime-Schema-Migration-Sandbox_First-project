package com.shadowbase.cdc;

import java.util.List;

/** A parameterised SQL statement derived from a {@link ChangeEvent}. */
public record SqlStatement(String sql, List<Object> params, List<String> paramColumns, String table, String op) {

    /** Human readable form used in the console, e.g. INSERT INTO "t" (...) VALUES (?, ?) -- [1, 'a'] */
    public String display() {
        return sql + "  -- " + params;
    }
}
