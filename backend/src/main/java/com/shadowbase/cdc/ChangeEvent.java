package com.shadowbase.cdc;

import java.util.Map;

/** One row-level change captured from production by Debezium. */
public record ChangeEvent(String schema, String table, Op op,
                          Map<String, Object> before, Map<String, Object> after, long tsMs) {

    public enum Op {
        CREATE, UPDATE, DELETE, READ;

        public static Op fromDebezium(String code) {
            return switch (code) {
                case "c" -> CREATE;
                case "u" -> UPDATE;
                case "d" -> DELETE;
                case "r" -> READ;
                default -> throw new IllegalArgumentException("Unknown Debezium op: " + code);
            };
        }
    }
}
