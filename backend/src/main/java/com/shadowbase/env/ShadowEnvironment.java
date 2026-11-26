package com.shadowbase.env;

import com.shadowbase.replay.ReplayMetrics;
import com.shadowbase.replay.Records.ReplayError;
import com.zaxxer.hikari.HikariDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;

/** A disposable cloned database (a Dockerised PostgreSQL started through Testcontainers). */
public class ShadowEnvironment {

    public enum Status { STARTING, READY, FAILED, STOPPED }

    private static final int MAX_ERRORS = 300;

    private final String id;
    private final String name;
    private final Instant createdAt = Instant.now();

    private volatile Status status = Status.STARTING;
    private volatile String statusMessage = "Starting container...";
    private volatile boolean replayEnabled = true;
    private volatile PostgreSQLContainer<?> container;
    private volatile HikariDataSource dataSource;
    private volatile String jdbcUrl;
    private volatile String username;
    private volatile int tables;
    private volatile long seededRows;

    private final ReplayMetrics metrics = new ReplayMetrics();
    private final Deque<ReplayError> errors = new ConcurrentLinkedDeque<>();
    private final Map<String, TableMeta> metaCache = new ConcurrentHashMap<>();
    private final List<MigrationRecord> migrations = new CopyOnWriteArrayList<>();

    public ShadowEnvironment(String id, String name) {
        this.id = id;
        this.name = name;
    }

    // ---- lifecycle ------------------------------------------------------

    public void attach(PostgreSQLContainer<?> container, HikariDataSource ds, String jdbcUrl, String username) {
        this.container = container;
        this.dataSource = ds;
        this.jdbcUrl = jdbcUrl;
        this.username = username;
    }

    public void markReady(int tables, long rows) {
        this.tables = tables;
        this.seededRows = rows;
        this.status = Status.READY;
        this.statusMessage = "Ready: " + tables + " tables, " + rows + " rows cloned";
    }

    public void markFailed(String message) {
        this.status = Status.FAILED;
        this.statusMessage = message;
    }

    public void setStatus(Status s, String message) {
        this.status = s;
        this.statusMessage = message;
    }

    // ---- errors / metadata ------------------------------------------------

    public void addError(ReplayError e) {
        errors.addFirst(e);
        while (errors.size() > MAX_ERRORS) {
            errors.pollLast();
        }
    }

    /** Oldest first, so the console reads like a terminal. */
    public List<ReplayError> errorsOldestFirst() {
        List<ReplayError> list = new ArrayList<>(errors);
        Collections.reverse(list);
        return list;
    }

    public void clearErrors() {
        errors.clear();
    }

    public void invalidateMeta() {
        metaCache.clear();
    }

    public TableMeta tableMeta(Connection c, String table) throws SQLException {
        TableMeta cached = metaCache.get(table);
        if (cached != null) return cached;

        DatabaseMetaData md = c.getMetaData();
        TreeMap<Integer, String> pkBySeq = new TreeMap<>();
        try (ResultSet rs = md.getPrimaryKeys(null, "public", table)) {
            while (rs.next()) pkBySeq.put(rs.getInt("KEY_SEQ"), rs.getString("COLUMN_NAME"));
        }
        Map<String, String> types = new HashMap<>();
        try (ResultSet rs = md.getColumns(null, "public", table, "%")) {
            while (rs.next()) types.put(rs.getString("COLUMN_NAME"), rs.getString("TYPE_NAME").toLowerCase());
        }
        TableMeta meta = new TableMeta(new ArrayList<>(pkBySeq.values()), types);
        if (!types.isEmpty()) metaCache.put(table, meta); // don't cache "table does not exist"
        return meta;
    }

    // ---- getters ----------------------------------------------------------

    public String id() { return id; }
    public String name() { return name; }
    public Status status() { return status; }
    public boolean replayEnabled() { return replayEnabled; }
    public void setReplayEnabled(boolean enabled) { this.replayEnabled = enabled; }
    public PostgreSQLContainer<?> container() { return container; }
    public HikariDataSource dataSource() { return dataSource; }
    public ReplayMetrics metrics() { return metrics; }
    public List<MigrationRecord> migrations() { return migrations; }
    public Instant createdAt() { return createdAt; }

    public boolean isActive() {
        return status == Status.STARTING || status == Status.READY;
    }

    public EnvironmentView view() {
        return new EnvironmentView(id, name, status, statusMessage, jdbcUrl, username, createdAt,
                replayEnabled, tables, seededRows);
    }
}
