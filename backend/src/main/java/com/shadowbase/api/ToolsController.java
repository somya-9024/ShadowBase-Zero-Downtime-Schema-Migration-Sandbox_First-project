package com.shadowbase.api;

import com.shadowbase.cdc.DebeziumEventParser;
import com.shadowbase.config.AppProperties;
import com.shadowbase.dev.TrafficGenerator;
import com.shadowbase.migration.MigrationAnalyzer;
import com.shadowbase.migration.MigrationAnalyzer.AnalysisResult;
import com.shadowbase.replay.ColumnUsageTracker;
import com.shadowbase.replay.Records.ColumnUsage;
import com.shadowbase.replay.ReplayService;
import com.shadowbase.stream.EventStreamService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

/** Analysis, usage statistics, live stream and demo helpers. */
@RestController
@RequestMapping("/api")
public class ToolsController {

    public record AnalyzeRequest(String script) {}

    private final MigrationAnalyzer analyzer;
    private final ColumnUsageTracker usage;
    private final EventStreamService stream;
    private final ReplayService replay;
    private final DebeziumEventParser parser;
    private final TrafficGenerator traffic;
    private final AppProperties props;

    public ToolsController(MigrationAnalyzer analyzer, ColumnUsageTracker usage, EventStreamService stream,
                           ReplayService replay, DebeziumEventParser parser, TrafficGenerator traffic,
                           AppProperties props) {
        this.analyzer = analyzer;
        this.usage = usage;
        this.stream = stream;
        this.replay = replay;
        this.parser = parser;
        this.traffic = traffic;
        this.props = props;
    }

    /** AST analysis of a migration script (JSqlParser) without touching any database. */
    @PostMapping("/analyze")
    public AnalysisResult analyze(@RequestBody AnalyzeRequest request) {
        return analyzer.analyze(request.script());
    }

    @GetMapping("/usage")
    public List<ColumnUsage> usage() {
        return usage.top(50);
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of("consumed", replay.consumed(),
                "kafkaEnabled", props.kafka().enabled(),
                "traffic", traffic.status());
    }

    /** One long-lived SSE connection per browser tab: events "metrics", "error", "replay", "environment", "usage". */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream() {
        return stream.subscribe();
    }

    // ---- demo helpers ------------------------------------------------------------------

    /** Feed a raw Debezium JSON envelope straight into the replayer (handy without Kafka). */
    @PostMapping(value = "/dev/events", consumes = {MediaType.APPLICATION_JSON_VALUE, MediaType.TEXT_PLAIN_VALUE})
    public Map<String, Object> injectEvent(@RequestBody String debeziumJson) {
        var event = parser.parse(debeziumJson);
        event.ifPresent(replay::onEvent);
        return Map.of("accepted", event.isPresent());
    }

    @GetMapping("/dev/traffic")
    public Map<String, Object> trafficStatus() {
        return traffic.status();
    }

    @PostMapping("/dev/traffic/start")
    public Map<String, Object> startTraffic(@RequestParam(required = false) String mode) {
        traffic.start(mode);
        return traffic.status();
    }

    @PostMapping("/dev/traffic/stop")
    public Map<String, Object> stopTraffic() {
        traffic.stop();
        return traffic.status();
    }

    @PostMapping("/dev/traffic/burst")
    public Map<String, Object> burst(@RequestParam(defaultValue = "20") int count) {
        traffic.burst(Math.min(Math.max(count, 1), 500));
        return Map.of("sent", count);
    }
}
