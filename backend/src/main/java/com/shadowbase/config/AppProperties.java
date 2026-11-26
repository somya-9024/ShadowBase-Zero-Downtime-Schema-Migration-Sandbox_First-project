package com.shadowbase.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "shadowbase")
public record AppProperties(Prod prod, Kafka kafka, Shadow shadow, Traffic traffic, Analysis analysis) {

    public record Prod(String url, String username, String password) {}

    public record Kafka(boolean enabled, String topicPattern) {}

    public record Shadow(String image, int maxEnvironments, int seedRowsPerTable) {}

    public record Traffic(boolean enabled, String mode, long intervalMs) {}

    public record Analysis(long heavyUsageThreshold) {}
}
