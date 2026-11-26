package com.shadowbase.api;

import com.shadowbase.env.EnvironmentView;
import com.shadowbase.env.MigrationRecord;
import com.shadowbase.env.ShadowEnvironment;
import com.shadowbase.env.ShadowEnvironmentService;
import com.shadowbase.env.ShadowEnvironmentService.TableInfo;
import com.shadowbase.migration.MigrationService;
import com.shadowbase.migration.MigrationService.MigrationResult;
import com.shadowbase.replay.Records.MetricsSnapshot;
import com.shadowbase.replay.Records.ReplayError;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.sql.SQLException;
import java.util.List;

/** Spin up / destroy shadow databases, inspect them and apply migrations. */
@RestController
@RequestMapping("/api/environments")
public class EnvironmentController {

    public record CreateRequest(String name) {}

    public record ReplayToggle(boolean enabled) {}

    public record MigrationRequest(String script, boolean dryRun) {}

    private final ShadowEnvironmentService environments;
    private final MigrationService migrations;

    public EnvironmentController(ShadowEnvironmentService environments, MigrationService migrations) {
        this.environments = environments;
        this.migrations = migrations;
    }

    @GetMapping
    public List<EnvironmentView> list() {
        return environments.list().stream().map(ShadowEnvironment::view).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public EnvironmentView create(@RequestBody(required = false) CreateRequest request) {
        return environments.create(request == null ? null : request.name());
    }

    @GetMapping("/{id}")
    public EnvironmentView get(@PathVariable String id) {
        return environments.get(id).view();
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void destroy(@PathVariable String id) {
        environments.destroy(id);
    }

    @PostMapping("/{id}/reset")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public EnvironmentView reset(@PathVariable String id) {
        return environments.reset(id);
    }

    @PutMapping("/{id}/replay")
    public EnvironmentView toggleReplay(@PathVariable String id, @RequestBody ReplayToggle toggle) {
        ShadowEnvironment env = environments.get(id);
        env.setReplayEnabled(toggle.enabled());
        return env.view();
    }

    @GetMapping("/{id}/schema")
    public List<TableInfo> schema(@PathVariable String id) throws SQLException {
        ShadowEnvironment env = environments.get(id);
        if (env.status() != ShadowEnvironment.Status.READY) {
            throw new IllegalStateException("Environment is not ready");
        }
        return environments.schemaOf(env);
    }

    @GetMapping("/{id}/errors")
    public List<ReplayError> errors(@PathVariable String id) {
        return environments.get(id).errorsOldestFirst();
    }

    @DeleteMapping("/{id}/errors")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clearErrors(@PathVariable String id) {
        ShadowEnvironment env = environments.get(id);
        env.clearErrors();
        env.metrics().reset();
    }

    @GetMapping("/{id}/metrics")
    public MetricsSnapshot metrics(@PathVariable String id) {
        ShadowEnvironment env = environments.get(id);
        return new MetricsSnapshot(env.id(), env.metrics().replayed(), env.metrics().failed(),
                env.metrics().errorRate(), 0, env.metrics().lastEventAt(), System.currentTimeMillis());
    }

    @GetMapping("/{id}/migrations")
    public List<MigrationRecord> history(@PathVariable String id) {
        return environments.get(id).migrations();
    }

    @PostMapping("/{id}/migrations")
    public MigrationResult migrate(@PathVariable String id, @RequestBody MigrationRequest request) {
        return migrations.apply(id, request.script(), request.dryRun());
    }
}
