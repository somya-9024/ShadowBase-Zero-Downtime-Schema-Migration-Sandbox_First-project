package com.shadowbase.env;

import java.time.Instant;

/** What the UI sees of an environment (no password, no container handle). */
public record EnvironmentView(String id, String name, ShadowEnvironment.Status status, String statusMessage,
                              String jdbcUrl, String username, Instant createdAt, boolean replayEnabled,
                              int tables, long seededRows) {}
