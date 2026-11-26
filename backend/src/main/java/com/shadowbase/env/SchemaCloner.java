package com.shadowbase.env;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Clones schema (tables, columns, PKs, unique indexes, FKs) and a slice of data from the
 * production database into a shadow database, purely through JDBC {@link DatabaseMetaData}.
 */
@Component
public class SchemaCloner {

    private static final Logger log = LoggerFactory.getLogger(SchemaCloner.class);
    private static final String SCHEMA = "public";

    private static final Set<String> PASSTHROUGH_TYPES = Set.of(
            "uuid", "json", "jsonb", "text", "bool", "int2", "int4", "int8", "float4", "float8",
            "date", "time", "timetz", "timestamp", "timestamptz", "bytea", "interval", "inet",
            "cidr", "macaddr", "money", "xml", "serial", "bigserial", "smallserial");

    public record CloneResult(int tables, long rows, List<String> warnings) {}

    public CloneResult cloneInto(DataSource prod, DataSource shadow, int seedRowsPerTable) throws SQLException {
        List<String> warnings = new ArrayList<>();
        List<String> tables = new ArrayList<>();
        List<String> postDataDdl = new ArrayList<>();
        Map<String, List<String>> serialColumns = new LinkedHashMap<>();
        long rows = 0;

        try (Connection pc = prod.getConnection(); Connection sc = shadow.getConnection()) {
            DatabaseMetaData md = pc.getMetaData();
            try (ResultSet rs = md.getTables(null, SCHEMA, "%", new String[]{"TABLE"})) {
                while (rs.next()) tables.add(rs.getString("TABLE_NAME"));
            }
            log.info("Cloning {} tables from production: {}", tables.size(), tables);

            // 1. CREATE TABLE
            try (Statement st = sc.createStatement()) {
                for (String t : tables) {
                    st.execute(createTableDdl(md, t, warnings, serialColumns));
                }
            }

            // 2. data (before indexes / FKs: cheaper and order independent)
            for (String t : tables) {
                rows += copyRows(pc, sc, t, seedRowsPerTable);
            }

            // 3. unique indexes + foreign keys
            for (String t : tables) {
                postDataDdl.addAll(uniqueIndexDdl(md, t));
            }
            for (String t : tables) {
                postDataDdl.addAll(foreignKeyDdl(md, t));
            }
            try (Statement st = sc.createStatement()) {
                for (String ddl : postDataDdl) {
                    try {
                        st.execute(ddl);
                    } catch (SQLException e) {
                        warnings.add("Skipped: " + ddl + " (" + e.getMessage() + ")");
                    }
                }
            }

            // 4. align serial sequences with the copied data
            for (var entry : serialColumns.entrySet()) {
                for (String col : entry.getValue()) {
                    String sql = "SELECT setval(pg_get_serial_sequence(?, ?), "
                            + "COALESCE((SELECT MAX(" + q(col) + ") FROM " + q(entry.getKey()) + "), 1))";
                    try (PreparedStatement ps = sc.prepareStatement(sql)) {
                        ps.setString(1, q(entry.getKey()));
                        ps.setString(2, col);
                        ps.execute();
                    } catch (SQLException e) {
                        warnings.add("Could not align sequence for " + entry.getKey() + "." + col);
                    }
                }
            }
        }
        warnings.forEach(w -> log.warn("Clone warning: {}", w));
        return new CloneResult(tables.size(), rows, warnings);
    }

    // ---- DDL generation -------------------------------------------------------

    private String createTableDdl(DatabaseMetaData md, String table, List<String> warnings,
                                  Map<String, List<String>> serialColumns) throws SQLException {
        List<String> defs = new ArrayList<>();
        try (ResultSet rs = md.getColumns(null, SCHEMA, table, "%")) {
            while (rs.next()) {
                String col = rs.getString("COLUMN_NAME");
                String typeName = rs.getString("TYPE_NAME");
                int size = rs.getInt("COLUMN_SIZE");
                int digits = rs.getInt("DECIMAL_DIGITS");
                boolean nullable = "YES".equalsIgnoreCase(rs.getString("IS_NULLABLE"));
                String def = rs.getString("COLUMN_DEF");
                boolean auto = "YES".equalsIgnoreCase(rs.getString("IS_AUTOINCREMENT"));

                String type = mapType(table, col, typeName, size, digits, warnings);
                StringBuilder sb = new StringBuilder(q(col)).append(' ').append(type);

                boolean serial = type.endsWith("serial");
                if (serial) {
                    serialColumns.computeIfAbsent(table, k -> new ArrayList<>()).add(col);
                } else if (auto && def == null) {
                    sb.append(" GENERATED BY DEFAULT AS IDENTITY");
                } else if (def != null && !def.toLowerCase().contains("nextval(")) {
                    sb.append(" DEFAULT ").append(def);
                }
                if (!nullable) sb.append(" NOT NULL");
                defs.add(sb.toString());
            }
        }

        TreeMap<Integer, String> pk = new TreeMap<>();
        try (ResultSet rs = md.getPrimaryKeys(null, SCHEMA, table)) {
            while (rs.next()) pk.put(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME"));
        }
        if (!pk.isEmpty()) {
            defs.add("PRIMARY KEY (" + pk.values().stream().map(SchemaCloner::q).collect(Collectors.joining(", ")) + ")");
        }
        return "CREATE TABLE " + q(table) + " (\n  " + String.join(",\n  ", defs) + "\n)";
    }

    private String mapType(String table, String col, String typeName, int size, int digits, List<String> warnings) {
        String t = typeName.toLowerCase();
        if (t.startsWith("_")) { // array type
            return mapType(table, col, t.substring(1), size, digits, warnings) + "[]";
        }
        return switch (t) {
            case "varchar" -> size > 0 && size < 10_485_760 ? "varchar(" + size + ")" : "varchar";
            case "bpchar" -> "char(" + Math.max(size, 1) + ")";
            case "numeric" -> size > 0 && size <= 1000 ? "numeric(" + size + "," + digits + ")" : "numeric";
            default -> {
                if (PASSTHROUGH_TYPES.contains(t)) yield t;
                warnings.add("Unsupported type '" + typeName + "' on " + table + "." + col + " cloned as text");
                yield "text";
            }
        };
    }

    private List<String> uniqueIndexDdl(DatabaseMetaData md, String table) throws SQLException {
        String pkName = null;
        try (ResultSet rs = md.getPrimaryKeys(null, SCHEMA, table)) {
            if (rs.next()) pkName = rs.getString("PK_NAME");
        }
        Map<String, TreeMap<Integer, String>> idx = new LinkedHashMap<>();
        try (ResultSet rs = md.getIndexInfo(null, SCHEMA, table, true, false)) {
            while (rs.next()) {
                String name = rs.getString("INDEX_NAME");
                String col = rs.getString("COLUMN_NAME");
                if (name == null || name.equals(pkName)) continue;
                if (col == null) { // expression index: not supported
                    idx.put(name, null);
                    continue;
                }
                if (idx.containsKey(name) && idx.get(name) == null) continue;
                idx.computeIfAbsent(name, k -> new TreeMap<>()).put(rs.getInt("ORDINAL_POSITION"), col);
            }
        }
        List<String> ddl = new ArrayList<>();
        idx.forEach((name, cols) -> {
            if (cols != null) {
                ddl.add("CREATE UNIQUE INDEX " + q(name) + " ON " + q(table) + " ("
                        + cols.values().stream().map(SchemaCloner::q).collect(Collectors.joining(", ")) + ")");
            }
        });
        return ddl;
    }

    private List<String> foreignKeyDdl(DatabaseMetaData md, String table) throws SQLException {
        record Fk(String refTable, TreeMap<Integer, String[]> cols) {}
        Map<String, Fk> fks = new LinkedHashMap<>();
        try (ResultSet rs = md.getImportedKeys(null, SCHEMA, table)) {
            while (rs.next()) {
                String name = rs.getString("FK_NAME");
                Fk fk = fks.computeIfAbsent(name, k -> {
                    try {
                        return new Fk(rs.getString("PKTABLE_NAME"), new TreeMap<>());
                    } catch (SQLException e) {
                        throw new IllegalStateException(e);
                    }
                });
                fk.cols().put(rs.getInt("KEY_SEQ"),
                        new String[]{rs.getString("FKCOLUMN_NAME"), rs.getString("PKCOLUMN_NAME")});
            }
        }
        List<String> ddl = new ArrayList<>();
        fks.forEach((name, fk) -> ddl.add("ALTER TABLE " + q(table) + " ADD CONSTRAINT " + q(name)
                + " FOREIGN KEY (" + fk.cols().values().stream().map(c -> q(c[0])).collect(Collectors.joining(", "))
                + ") REFERENCES " + q(fk.refTable()) + " ("
                + fk.cols().values().stream().map(c -> q(c[1])).collect(Collectors.joining(", ")) + ")"));
        return ddl;
    }

    // ---- data ------------------------------------------------------------------

    private long copyRows(Connection prod, Connection shadow, String table, int limit) throws SQLException {
        long copied = 0;
        try (Statement st = prod.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM " + q(table) + " LIMIT " + limit)) {
            ResultSetMetaData rmd = rs.getMetaData();
            int n = rmd.getColumnCount();
            List<String> cols = new ArrayList<>();
            for (int i = 1; i <= n; i++) cols.add(q(rmd.getColumnName(i)));
            String sql = "INSERT INTO " + q(table) + " (" + String.join(", ", cols) + ") VALUES ("
                    + "?, ".repeat(n).replaceAll(", $", "") + ")";
            try (PreparedStatement ps = shadow.prepareStatement(sql)) {
                int batch = 0;
                while (rs.next()) {
                    for (int i = 1; i <= n; i++) ps.setObject(i, rs.getObject(i));
                    ps.addBatch();
                    copied++;
                    if (++batch % 200 == 0) ps.executeBatch();
                }
                ps.executeBatch();
            }
        }
        return copied;
    }

    static String q(String ident) {
        return "\"" + ident.replace("\"", "\"\"") + "\"";
    }
}
