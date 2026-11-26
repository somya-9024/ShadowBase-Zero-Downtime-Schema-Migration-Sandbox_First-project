package com.shadowbase.replay;

import com.shadowbase.cdc.ChangeEvent;
import com.shadowbase.cdc.SqlStatement;
import com.shadowbase.cdc.SqlStatementBuilder;
import com.shadowbase.cdc.ValueCoercer;
import com.shadowbase.env.ShadowEnvironment;
import com.shadowbase.env.ShadowEnvironmentService;
import com.shadowbase.env.TableMeta;
import com.shadowbase.replay.Records.ReplayError;
import com.shadowbase.replay.Records.ReplayLog;
import com.shadowbase.stream.EventStreamService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The heart of ShadowBase: takes every production change event and re-executes the identical
 * statement against every ready shadow database, recording successes and SQL exceptions.
 */
@Service
public class ReplayService {

    private static final Logger log = LoggerFactory.getLogger(ReplayService.class);

    private final ShadowEnvironmentService environments;
    private final SqlStatementBuilder builder;
    private final ColumnUsageTracker usage;
    private final EventStreamService stream;
    private final AtomicLong consumed = new AtomicLong();

    public ReplayService(ShadowEnvironmentService environments, SqlStatementBuilder builder,
                         ColumnUsageTracker usage, EventStreamService stream) {
        this.environments = environments;
        this.builder = builder;
        this.usage = usage;
        this.stream = stream;
    }

    public long consumed() {
        return consumed.get();
    }

    /** Entry point used by the Kafka listener (and the dev endpoints). */
    public void onEvent(ChangeEvent event) {
        consumed.incrementAndGet();
        usage.record(event.table(), touchedColumns(event));
        for (ShadowEnvironment env : environments.activeForReplay()) {
            replay(env, event);
        }
    }

    void replay(ShadowEnvironment env, ChangeEvent event) {
        long start = System.nanoTime();
        SqlStatement stmt = null;
        try (Connection c = env.dataSource().getConnection()) {
            TableMeta meta = env.tableMeta(c, event.table());
            stmt = builder.build(event, meta.primaryKey());
            try (PreparedStatement ps = c.prepareStatement(stmt.sql())) {
                for (int i = 0; i < stmt.params().size(); i++) {
                    String type = meta.columnTypes().get(stmt.paramColumns().get(i));
                    ps.setObject(i + 1, ValueCoercer.coerce(stmt.params().get(i), type));
                }
                ps.executeUpdate();
            }
            env.metrics().success();
            if (stream.hasSubscribers()) {
                stream.publish("replay", new ReplayLog(env.id(), System.currentTimeMillis(), event.table(),
                        stmt.op(), stmt.display(), (System.nanoTime() - start) / 1000));
            }
        } catch (SQLException ex) {
            recordFailure(env, event, stmt, ex.getMessage(), ex.getSQLState());
        } catch (RuntimeException ex) {
            recordFailure(env, event, stmt, ex.getMessage(), null);
        }
    }

    private void recordFailure(ShadowEnvironment env, ChangeEvent event, SqlStatement stmt, String message, String sqlState) {
        env.metrics().failure();
        ReplayError err = new ReplayError(UUID.randomUUID().toString().substring(0, 8), env.id(),
                System.currentTimeMillis(), event.table(),
                stmt != null ? stmt.op() : event.op().name(),
                stmt != null ? stmt.display() : "(statement could not be built)",
                firstLine(message), sqlState);
        env.addError(err);
        stream.publish("error", err);
        log.debug("Replay failure on {}: {}", env.id(), err.message());
    }

    private static Set<String> touchedColumns(ChangeEvent e) {
        Set<String> cols = new LinkedHashSet<>();
        if (e.after() != null) cols.addAll(e.after().keySet());
        if (e.op() == ChangeEvent.Op.DELETE && e.before() != null) cols.addAll(e.before().keySet());
        return cols;
    }

    private static String firstLine(String m) {
        if (m == null) return "unknown error";
        int nl = m.indexOf('\n');
        return nl > 0 ? m.substring(0, nl).trim() : m.trim();
    }
}
