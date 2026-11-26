package com.shadowbase.cdc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Parses a Debezium change-event envelope:
 * {"before":{..},"after":{..},"source":{"schema":"public","table":"orders"},"op":"c","ts_ms":123}
 * Works with and without the Kafka-Connect "schema/payload" wrapper.
 */
@Component
public class DebeziumEventParser {

    private static final TypeReference<LinkedHashMap<String, Object>> ROW = new TypeReference<>() {};
    private final ObjectMapper mapper;

    public DebeziumEventParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** @return empty for tombstones / non-change messages */
    public Optional<ChangeEvent> parse(String json) {
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        final JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid Debezium JSON: " + e.getOriginalMessage(), e);
        }
        JsonNode payload = root.has("payload") && !root.get("payload").isNull() ? root.get("payload") : root;
        if (!payload.has("op") || !payload.has("source")) {
            return Optional.empty();
        }
        JsonNode source = payload.get("source");
        String table = source.path("table").asText("");
        if (table.isEmpty()) {
            return Optional.empty();
        }
        String schema = source.path("schema").asText("public");
        ChangeEvent.Op op = ChangeEvent.Op.fromDebezium(payload.get("op").asText());
        long ts = payload.path("ts_ms").asLong(System.currentTimeMillis());
        return Optional.of(new ChangeEvent(schema, table, op,
                toRow(payload.get("before")), toRow(payload.get("after")), ts));
    }

    private Map<String, Object> toRow(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        return mapper.convertValue(node, ROW);
    }
}
