package com.shadowbase.replay;

/** Small DTOs pushed to the UI. */
public final class Records {
    private Records() {}

    /** A replay that failed on the shadow database (e.g. column does not exist). */
    public record ReplayError(String id, String envId, long timestamp, String table, String op,
                              String sql, String message, String sqlState) {}

    /** A replay that succeeded. */
    public record ReplayLog(String envId, long timestamp, String table, String op, String sql, long micros) {}

    public record MetricsSnapshot(String envId, long replayed, long failed, double errorRate,
                                  double qps, long lastEventAt, long timestamp) {}

    public record ColumnUsage(String table, String column, long count) {}
}
