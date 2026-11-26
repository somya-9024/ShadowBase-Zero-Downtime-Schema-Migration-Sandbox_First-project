package com.shadowbase.migration;

import com.shadowbase.env.MigrationRecord;
import com.shadowbase.env.ShadowEnvironment;
import com.shadowbase.env.ShadowEnvironmentService;
import com.shadowbase.migration.MigrationAnalyzer.AnalysisResult;
import com.shadowbase.stream.EventStreamService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Applies a migration script to a shadow database inside ONE transaction (PostgreSQL has transactional DDL). */
@Service
public class MigrationService {

    private static final Logger log = LoggerFactory.getLogger(MigrationService.class);

    public record MigrationResult(boolean success, boolean committed, boolean dryRun, long durationMs,
                                  String message, String sqlState, AnalysisResult analysis) {}

    private final ShadowEnvironmentService environments;
    private final MigrationAnalyzer analyzer;
    private final EventStreamService stream;

    public MigrationService(ShadowEnvironmentService environments, MigrationAnalyzer analyzer, EventStreamService stream) {
        this.environments = environments;
        this.analyzer = analyzer;
        this.stream = stream;
    }

    /**
     * @param dryRun execute for validation, then roll back
     */
    public MigrationResult apply(String envId, String script, boolean dryRun) {
        ShadowEnvironment env = environments.get(envId);
        if (env.status() != ShadowEnvironment.Status.READY) {
            throw new IllegalStateException("Environment is not ready (status: " + env.status() + ")");
        }
        if (script == null || script.isBlank()) {
            throw new IllegalArgumentException("Migration script is empty");
        }

        AnalysisResult analysis = analyzer.analyze(script);
        long start = System.currentTimeMillis();
        Connection c = null;
        MigrationResult result;
        try {
            c = env.dataSource().getConnection();
            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                st.execute("SET LOCAL statement_timeout = '30s'");
                st.execute(script);
            }
            if (dryRun) {
                c.rollback();
            } else {
                c.commit();
                env.invalidateMeta(); // PK / column types may have changed
            }
            result = new MigrationResult(true, !dryRun, dryRun, System.currentTimeMillis() - start,
                    dryRun ? "Script is valid on the shadow schema (rolled back, nothing changed)."
                            : "Migration committed to the shadow database.",
                    null, analysis);
        } catch (SQLException ex) {
            rollbackQuietly(c);
            log.info("Migration failed on {}: {}", envId, ex.getMessage());
            result = new MigrationResult(false, false, dryRun, System.currentTimeMillis() - start,
                    ex.getMessage(), ex.getSQLState(), analysis);
        } finally {
            closeQuietly(c);
        }

        if (!dryRun) {
            env.migrations().add(new MigrationRecord(UUID.randomUUID().toString().substring(0, 8), Instant.now(),
                    result.success(), result.committed(), script, result.message()));
        }
        stream.publish("migration", Map.of("envId", envId, "success", result.success(), "dryRun", dryRun,
                "message", result.message() == null ? "" : result.message()));
        return result;
    }

    private static void rollbackQuietly(Connection c) {
        if (c == null) return;
        try {
            c.rollback();
        } catch (SQLException ignore) {
            // connection is being discarded anyway
        }
    }

    private static void closeQuietly(Connection c) {
        if (c == null) return;
        try {
            c.setAutoCommit(true);
            c.close();
        } catch (SQLException ignore) {
            // nothing to do
        }
    }
}
