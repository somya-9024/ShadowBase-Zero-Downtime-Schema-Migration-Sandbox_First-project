package com.shadowbase.cdc;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Turns a row-level change event into the equivalent INSERT / UPDATE / DELETE.
 * Primary key columns come from the SHADOW database metadata, so a migration that
 * changes the schema is reflected immediately in the replayed SQL.
 */
@Component
public class SqlStatementBuilder {

    public SqlStatement build(ChangeEvent e, List<String> pk) {
        return switch (e.op()) {
            case CREATE, READ -> insert(e, pk);
            case UPDATE -> update(e, pk);
            case DELETE -> delete(e, pk);
        };
    }

    private SqlStatement insert(ChangeEvent e, List<String> pk) {
        Map<String, Object> row = require(e.after(), "after", e);
        List<String> cols = new ArrayList<>(row.keySet());
        StringBuilder sql = new StringBuilder("INSERT INTO ").append(q(e.table()))
                .append(" (").append(join(cols)).append(") VALUES (")
                .append("?, ".repeat(cols.size()).replaceAll(", $", "")).append(")");
        // The shadow was seeded from a prod snapshot; rows may already exist.
        if (!pk.isEmpty() && cols.containsAll(pk)) {
            sql.append(" ON CONFLICT (").append(join(pk)).append(") DO NOTHING");
        }
        List<Object> params = new ArrayList<>();
        for (String c : cols) params.add(row.get(c));
        return new SqlStatement(sql.toString(), params, cols, e.table(), "INSERT");
    }

    private SqlStatement update(ChangeEvent e, List<String> pk) {
        Map<String, Object> after = require(e.after(), "after", e);
        Map<String, Object> keySource = (e.before() != null && !e.before().isEmpty()) ? e.before() : after;
        List<String> setCols = new ArrayList<>(after.keySet());
        List<String> whereCols = pk.isEmpty() ? new ArrayList<>(keySource.keySet()) : pk;

        StringBuilder sql = new StringBuilder("UPDATE ").append(q(e.table())).append(" SET ")
                .append(setCols.stream().map(c -> q(c) + " = ?").collect(Collectors.joining(", ")));
        sql.append(where(whereCols, !pk.isEmpty()));

        List<Object> params = new ArrayList<>();
        List<String> paramCols = new ArrayList<>();
        for (String c : setCols) { params.add(after.get(c)); paramCols.add(c); }
        for (String c : whereCols) { params.add(valueOf(keySource, after, c, e)); paramCols.add(c); }
        return new SqlStatement(sql.toString(), params, paramCols, e.table(), "UPDATE");
    }

    private SqlStatement delete(ChangeEvent e, List<String> pk) {
        Map<String, Object> before = require(e.before(), "before", e);
        List<String> whereCols = pk.isEmpty() ? new ArrayList<>(before.keySet()) : pk;
        StringBuilder sql = new StringBuilder("DELETE FROM ").append(q(e.table()))
                .append(where(whereCols, !pk.isEmpty()));
        List<Object> params = new ArrayList<>();
        for (String c : whereCols) params.add(valueOf(before, null, c, e));
        return new SqlStatement(sql.toString(), params, whereCols, e.table(), "DELETE");
    }

    // ---- helpers -------------------------------------------------------

    private static String where(List<String> cols, boolean byPrimaryKey) {
        // Without a primary key we match on every column; IS NOT DISTINCT FROM is NULL-safe.
        String op = byPrimaryKey ? " = ?" : null;
        return " WHERE " + cols.stream()
                .map(c -> byPrimaryKey ? q(c) + op : q(c) + " IS NOT DISTINCT FROM ?")
                .collect(Collectors.joining(" AND "));
    }

    private static Object valueOf(Map<String, Object> primary, Map<String, Object> fallback, String col, ChangeEvent e) {
        if (primary.containsKey(col)) return primary.get(col);
        if (fallback != null && fallback.containsKey(col)) return fallback.get(col);
        throw new IllegalStateException("Key column '" + col + "' missing in change event for table " + e.table());
    }

    private static Map<String, Object> require(Map<String, Object> m, String name, ChangeEvent e) {
        if (m == null || m.isEmpty()) {
            throw new IllegalStateException("Change event " + e.op() + " on " + e.table() + " has no '" + name + "' image");
        }
        return m;
    }

    public static String q(String ident) {
        return "\"" + ident.replace("\"", "\"\"") + "\"";
    }

    private static String join(List<String> cols) {
        return cols.stream().map(SqlStatementBuilder::q).collect(Collectors.joining(", "));
    }
}
