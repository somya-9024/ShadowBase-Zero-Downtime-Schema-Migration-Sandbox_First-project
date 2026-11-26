package com.shadowbase.cdc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Debezium encodes temporal types as numbers (epoch micros / days). The shadow column type
 * (from JDBC metadata) tells us how to turn them back into something the driver can bind.
 */
public final class ValueCoercer {

    private static final ObjectMapper JSON = new ObjectMapper();

    private ValueCoercer() {}

    public static Object coerce(Object value, String pgTypeName) {
        if (value == null) return null;

        if (value instanceof Number n && pgTypeName != null) {
            long x = n.longValue();
            switch (pgTypeName) {
                case "timestamp", "timestamptz" -> {
                    // adaptive precision: micros for timestamp(4..6), millis for timestamp(1..3)
                    Instant i = Math.abs(x) >= 100_000_000_000_000L
                            ? Instant.ofEpochSecond(Math.floorDiv(x, 1_000_000L), Math.floorMod(x, 1_000_000L) * 1000L)
                            : Instant.ofEpochMilli(x);
                    return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
                }
                case "date" -> {
                    return LocalDate.ofEpochDay(x);
                }
                case "time" -> {
                    return LocalTime.ofNanoOfDay(x * 1000L);
                }
                default -> {
                    return value;
                }
            }
        }
        if (value instanceof Map<?, ?> m) {
            try {
                return JSON.writeValueAsString(m);
            } catch (JsonProcessingException e) {
                return m.toString();
            }
        }
        if (value instanceof List<?> l) { // PostgreSQL array literal
            return "{" + l.stream().map(String::valueOf).collect(Collectors.joining(",")) + "}";
        }
        return value;
    }
}
