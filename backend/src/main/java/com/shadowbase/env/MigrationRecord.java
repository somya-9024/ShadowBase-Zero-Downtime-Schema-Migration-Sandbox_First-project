package com.shadowbase.env;

import java.time.Instant;

public record MigrationRecord(String id, Instant appliedAt, boolean success, boolean committed,
                              String script, String message) {}
