package com.shadowbase.flow;

import com.shadowbase.cdc.ChangeEvent;
import com.shadowbase.cdc.SqlStatementBuilder;
import com.shadowbase.config.AppProperties;
import com.shadowbase.env.SchemaCloner;
import com.shadowbase.env.ShadowEnvironment;
import com.shadowbase.env.ShadowEnvironmentService;
import com.shadowbase.migration.MigrationAnalyzer;
import com.shadowbase.migration.MigrationService;
import com.shadowbase.migration.MigrationService.MigrationResult;
import com.shadowbase.replay.ColumnUsageTracker;
import com.shadowbase.replay.Records.ReplayError;
import com.shadowbase.replay.ReplayService;
import com.shadowbase.stream.EventStreamService;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end flow against REAL Docker databases (needs Docker):
 * prod container -> ShadowBase clones it into a second container -> CDC events are replayed ->
 * a breaking migration is detected, applied and shows up as SQL exceptions.
 * Run with: mvn verify
 */
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ShadowBaseFlowIT {

    @Container
    static final PostgreSQLContainer<?> PROD = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("prod").withInitScript("prod-init.sql");

    static HikariDataSource prodDs;
    static ShadowEnvironmentService envService;
    static ColumnUsageTracker usage;
    static ReplayService replay;
    static MigrationService migrations;
    static MigrationAnalyzer analyzer;
    static ShadowEnvironment env;

    @BeforeAll
    static void wire() {
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(PROD.getJdbcUrl());
        hc.setUsername(PROD.getUsername());
        hc.setPassword(PROD.getPassword());
        hc.setMaximumPoolSize(2);
        prodDs = new HikariDataSource(hc);

        AppProperties props = new AppProperties(
                new AppProperties.Prod(PROD.getJdbcUrl(), PROD.getUsername(), PROD.getPassword()),
                new AppProperties.Kafka(false, ".*"),
                new AppProperties.Shadow("postgres:16-alpine", 3, 1000),
                new AppProperties.Traffic(false, "prod", 400),
                new AppProperties.Analysis(10));

        EventStreamService stream = new EventStreamService();
        usage = new ColumnUsageTracker();
        envService = new ShadowEnvironmentService(props, prodDs, new SchemaCloner(), stream);
        replay = new ReplayService(envService, new SqlStatementBuilder(), usage, stream);
        analyzer = new MigrationAnalyzer(usage, props);
        migrations = new MigrationService(envService, analyzer, stream);

        env = envService.register("it-shadow");
        envService.provision(env); // starts the shadow PostgreSQL container via Testcontainers
    }

    @AfterAll
    static void cleanup() {
        if (env != null) envService.destroy(env.id());
        if (prodDs != null) prodDs.close();
    }

    // ---- helpers --------------------------------------------------------------------

    private static long count(String sql) throws SQLException {
        try (Connection c = env.dataSource().getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static Map<String, Object> customer(long id, String phone) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", id);
        row.put("email", "it" + id + "@example.com");
        row.put("full_name", "Test " + id);
        row.put("phone", phone);
        row.put("created_at", 1_704_164_645_123_456L); // Debezium micros
        return row;
    }

    private static ChangeEvent insertCustomer(long id) {
        return new ChangeEvent("public", "customers", ChangeEvent.Op.CREATE, null, customer(id, "+91-1"), 0);
    }

    // ---- tests --------------------------------------------------------------------

    @Test
    @Order(1)
    void schemaAndDataAreClonedFromProduction() throws Exception {
        assertThat(env.status()).isEqualTo(ShadowEnvironment.Status.READY);
        assertThat(envService.schemaOf(env)).extracting(ShadowEnvironmentService.TableInfo::name)
                .containsExactly("customers", "order_items", "orders", "products");
        assertThat(count("SELECT COUNT(*) FROM customers")).isEqualTo(5);
        assertThat(count("SELECT COUNT(*) FROM order_items")).isEqualTo(4);
        // FK and unique index were cloned too
        assertThat(count("SELECT COUNT(*) FROM information_schema.table_constraints WHERE constraint_type = 'FOREIGN KEY'"))
                .isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM pg_indexes WHERE tablename = 'customers' AND indexdef LIKE '%UNIQUE%'"))
                .isGreaterThanOrEqualTo(1);
    }

    @Test
    @Order(2)
    void insertUpdateDeleteAreReplayed() throws Exception {
        replay.onEvent(insertCustomer(500));
        assertThat(count("SELECT COUNT(*) FROM customers WHERE id = 500")).isEqualTo(1);
        // timestamp coerced from epoch micros
        assertThat(count("SELECT COUNT(*) FROM customers WHERE id = 500 AND created_at = TIMESTAMP '2024-01-02 03:04:05.123456'"))
                .isEqualTo(1);

        Map<String, Object> after = customer(500, "+91-2");
        replay.onEvent(new ChangeEvent("public", "customers", ChangeEvent.Op.UPDATE, customer(500, "+91-1"), after, 0));
        assertThat(count("SELECT COUNT(*) FROM customers WHERE id = 500 AND phone = '+91-2'")).isEqualTo(1);

        // duplicate insert (already in the seed snapshot) is idempotent, not an error
        replay.onEvent(insertCustomer(500));

        replay.onEvent(new ChangeEvent("public", "customers", ChangeEvent.Op.DELETE, after, null, 0));
        assertThat(count("SELECT COUNT(*) FROM customers WHERE id = 500")).isZero();

        assertThat(env.metrics().failed()).isZero();
        assertThat(env.metrics().replayed()).isEqualTo(4);
    }

    @Test
    @Order(3)
    void failedMigrationRollsBackCompletely() throws Exception {
        MigrationResult r = migrations.apply(env.id(),
                "ALTER TABLE customers ADD COLUMN temp_col INT; ALTER TABLE does_not_exist ADD COLUMN y INT;", false);
        assertThat(r.success()).isFalse();
        assertThat(r.sqlState()).isEqualTo("42P01"); // undefined_table
        assertThat(count("SELECT COUNT(*) FROM information_schema.columns WHERE table_name='customers' AND column_name='temp_col'"))
                .isZero();
    }

    @Test
    @Order(4)
    void droppingAHotColumnIsWarnedValidatedThenAppliedAndBreaksReplay() throws Exception {
        for (int i = 0; i < 15; i++) replay.onEvent(insertCustomer(600 + i)); // live traffic touches "phone"

        String script = "ALTER TABLE customers DROP COLUMN phone;";
        var analysis = analyzer.analyze(script);
        assertThat(analysis.blocking()).isTrue();
        assertThat(analysis.warnings()).anyMatch(w -> w.code().equals("DROP_COLUMN") && w.severity().equals("HIGH"));

        // dry run validates and rolls back
        MigrationResult dry = migrations.apply(env.id(), script, true);
        assertThat(dry.success()).isTrue();
        assertThat(dry.committed()).isFalse();
        assertThat(count("SELECT COUNT(*) FROM information_schema.columns WHERE table_name='customers' AND column_name='phone'"))
                .isEqualTo(1);

        long errorsBefore = env.metrics().failed();
        MigrationResult applied = migrations.apply(env.id(), script, false);
        assertThat(applied.success()).isTrue();
        assertThat(applied.committed()).isTrue();
        assertThat(env.migrations()).hasSize(2); // the failed one from test 3 + this one

        // the same production traffic now fails against the new schema
        replay.onEvent(insertCustomer(700));
        assertThat(env.metrics().failed()).isEqualTo(errorsBefore + 1);
        List<ReplayError> errors = env.errorsOldestFirst();
        ReplayError last = errors.get(errors.size() - 1);
        assertThat(last.sqlState()).isEqualTo("42703"); // undefined_column
        assertThat(last.message()).contains("phone");
        assertThat(last.table()).isEqualTo("customers");

        // an event without the dropped column replays fine ("fix the migration script safely")
        Map<String, Object> row = customer(701, null);
        row.remove("phone");
        long ok = env.metrics().replayed();
        replay.onEvent(new ChangeEvent("public", "customers", ChangeEvent.Op.CREATE, null, row, 0));
        assertThat(env.metrics().replayed()).isEqualTo(ok + 1);
    }
}
