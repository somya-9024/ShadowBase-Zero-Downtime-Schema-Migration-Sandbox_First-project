package com.shadowbase.env;

import com.shadowbase.api.NotFoundException;
import com.shadowbase.config.AppProperties;
import com.shadowbase.stream.EventStreamService;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Creates and destroys shadow environments. Every environment is a real PostgreSQL Docker
 * container started programmatically with the Testcontainers API.
 */
@Service
public class ShadowEnvironmentService {

    private static final Logger log = LoggerFactory.getLogger(ShadowEnvironmentService.class);

    public record ColumnInfo(String name, String type, boolean nullable, boolean primaryKey) {}

    public record TableInfo(String name, List<ColumnInfo> columns) {}

    private final Map<String, ShadowEnvironment> envs = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "shadow-provisioner");
        t.setDaemon(true);
        return t;
    });

    private final AppProperties props;
    private final DataSource prod;
    private final SchemaCloner cloner;
    private final EventStreamService stream;

    public ShadowEnvironmentService(AppProperties props, @Qualifier("prodDataSource") DataSource prod,
                                    SchemaCloner cloner, EventStreamService stream) {
        this.props = props;
        this.prod = prod;
        this.cloner = cloner;
        this.stream = stream;
    }

    // ---- create ----------------------------------------------------------------

    /** Registers the environment and provisions it in the background (container start takes a few seconds). */
    public EnvironmentView create(String name) {
        ShadowEnvironment env = register(name);
        executor.submit(() -> provision(env));
        return env.view();
    }

    public ShadowEnvironment register(String name) {
        long active = envs.values().stream().filter(ShadowEnvironment::isActive).count();
        if (active >= props.shadow().maxEnvironments()) {
            throw new IllegalStateException("Maximum of " + props.shadow().maxEnvironments()
                    + " shadow environments reached. Destroy one first.");
        }
        String id = UUID.randomUUID().toString().substring(0, 8);
        String label = (name == null || name.isBlank()) ? "shadow-" + id : name.trim();
        ShadowEnvironment env = new ShadowEnvironment(id, label);
        envs.put(id, env);
        return env;
    }

    /** Blocking: starts the container, clones the prod schema + data. */
    public void provision(ShadowEnvironment env) {
        try {
            publish(env, "Starting PostgreSQL container...");
            PostgreSQLContainer<?> pg = new PostgreSQLContainer<>(DockerImageName.parse(props.shadow().image()))
                    .withDatabaseName("shadow")
                    .withUsername("shadow")
                    .withPassword("shadow")
                    .withLabel("shadowbase.env", env.id());
            pg.start();

            String url = pg.getJdbcUrl();
            // unknown-typed string params let PostgreSQL coerce uuid/jsonb/enum columns itself
            url += (url.contains("?") ? "&" : "?") + "stringtype=unspecified";

            HikariConfig hc = new HikariConfig();
            hc.setPoolName("shadow-" + env.id());
            hc.setJdbcUrl(url);
            hc.setUsername(pg.getUsername());
            hc.setPassword(pg.getPassword());
            hc.setMaximumPoolSize(4);
            hc.setConnectionTimeout(10_000);
            env.attach(pg, new HikariDataSource(hc), url, pg.getUsername());

            publish(env, "Cloning schema and data from production...");
            SchemaCloner.CloneResult r = cloner.cloneInto(prod, env.dataSource(), props.shadow().seedRowsPerTable());
            env.markReady(r.tables(), r.rows());
            log.info("Shadow environment {} ready at {}", env.id(), url);
        } catch (Throwable t) {
            log.error("Provisioning of environment {} failed", env.id(), t);
            env.markFailed(rootMessage(t));
            teardown(env);
        } finally {
            stream.publish("environment", env.view());
        }
    }

    // ---- reset / destroy -------------------------------------------------------------

    /** Throws the shadow DB schema away and clones it again from production. */
    public EnvironmentView reset(String id) {
        ShadowEnvironment env = get(id);
        executor.submit(() -> {
            try {
                env.setStatus(ShadowEnvironment.Status.STARTING, "Re-cloning from production...");
                stream.publish("environment", env.view());
                try (Connection c = env.dataSource().getConnection(); Statement st = c.createStatement()) {
                    st.execute("DROP SCHEMA public CASCADE");
                    st.execute("CREATE SCHEMA public");
                }
                env.invalidateMeta();
                env.metrics().reset();
                env.clearErrors();
                SchemaCloner.CloneResult r = cloner.cloneInto(prod, env.dataSource(), props.shadow().seedRowsPerTable());
                env.markReady(r.tables(), r.rows());
            } catch (Throwable t) {
                log.error("Reset of {} failed", id, t);
                env.markFailed(rootMessage(t));
            } finally {
                stream.publish("environment", env.view());
            }
        });
        return env.view();
    }

    public void destroy(String id) {
        ShadowEnvironment env = get(id);
        env.setStatus(ShadowEnvironment.Status.STOPPED, "Destroyed");
        teardown(env);
        envs.remove(id);
        stream.publish("environment-removed", Map.of("id", id));
    }

    private void teardown(ShadowEnvironment env) {
        try {
            if (env.dataSource() != null) env.dataSource().close();
        } catch (Exception e) {
            log.debug("closing pool failed: {}", e.getMessage());
        }
        try {
            if (env.container() != null) env.container().stop();
        } catch (Exception e) {
            log.warn("stopping container of {} failed: {}", env.id(), e.getMessage());
        }
    }

    @PreDestroy
    void shutdown() {
        envs.values().forEach(this::teardown);
        executor.shutdownNow();
    }

    // ---- queries ---------------------------------------------------------------------

    public ShadowEnvironment get(String id) {
        ShadowEnvironment env = envs.get(id);
        if (env == null) throw new NotFoundException("Environment not found: " + id);
        return env;
    }

    public List<ShadowEnvironment> list() {
        return envs.values().stream().sorted(Comparator.comparing(ShadowEnvironment::createdAt)).toList();
    }

    /** Environments that should receive replayed production traffic right now. */
    public List<ShadowEnvironment> activeForReplay() {
        return envs.values().stream()
                .filter(e -> e.status() == ShadowEnvironment.Status.READY && e.replayEnabled())
                .toList();
    }

    public List<TableInfo> schemaOf(ShadowEnvironment env) throws SQLException {
        List<TableInfo> result = new ArrayList<>();
        try (Connection c = env.dataSource().getConnection()) {
            DatabaseMetaData md = c.getMetaData();
            List<String> tables = new ArrayList<>();
            try (ResultSet rs = md.getTables(null, "public", "%", new String[]{"TABLE"})) {
                while (rs.next()) tables.add(rs.getString("TABLE_NAME"));
            }
            for (String t : tables) {
                Set<String> pk = new HashSet<>();
                try (ResultSet rs = md.getPrimaryKeys(null, "public", t)) {
                    while (rs.next()) pk.add(rs.getString("COLUMN_NAME"));
                }
                List<ColumnInfo> cols = new ArrayList<>();
                try (ResultSet rs = md.getColumns(null, "public", t, "%")) {
                    while (rs.next()) {
                        String name = rs.getString("COLUMN_NAME");
                        cols.add(new ColumnInfo(name, rs.getString("TYPE_NAME"),
                                "YES".equalsIgnoreCase(rs.getString("IS_NULLABLE")), pk.contains(name)));
                    }
                }
                result.add(new TableInfo(t, cols));
            }
        }
        result.sort(Comparator.comparing(TableInfo::name));
        return result;
    }

    private void publish(ShadowEnvironment env, String message) {
        env.setStatus(ShadowEnvironment.Status.STARTING, message);
        stream.publish("environment", env.view());
    }

    private static String rootMessage(Throwable t) {
        Throwable r = t;
        while (r.getCause() != null && r.getCause() != r) r = r.getCause();
        String m = r.getMessage() != null ? r.getMessage() : r.getClass().getSimpleName();
        return m.length() > 300 ? m.substring(0, 300) + "..." : m;
    }
}
