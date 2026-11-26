package com.shadowbase.stream;

import com.shadowbase.env.ShadowEnvironment;
import com.shadowbase.env.ShadowEnvironmentService;
import com.shadowbase.replay.ColumnUsageTracker;
import com.shadowbase.replay.Records.MetricsSnapshot;
import com.shadowbase.replay.ReplayService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/** Pushes a metrics snapshot per environment to the browser once per second. */
@Component
public class MetricsPublisher {

    private final ShadowEnvironmentService environments;
    private final EventStreamService stream;
    private final ColumnUsageTracker usage;
    private final ReplayService replay;

    private final Map<String, long[]> previous = new HashMap<>(); // envId -> [total, timestampMs]

    public MetricsPublisher(ShadowEnvironmentService environments, EventStreamService stream,
                            ColumnUsageTracker usage, ReplayService replay) {
        this.environments = environments;
        this.stream = stream;
        this.usage = usage;
        this.replay = replay;
    }

    @Scheduled(fixedRate = 1000)
    public void publish() {
        if (!stream.hasSubscribers()) return;
        long now = System.currentTimeMillis();
        for (ShadowEnvironment env : environments.list()) {
            stream.publish("metrics", snapshot(env, now));
        }
        stream.publish("usage", Map.of("consumed", replay.consumed(), "columns", usage.top(8)));
    }

    public MetricsSnapshot snapshot(ShadowEnvironment env, long now) {
        long total = env.metrics().replayed() + env.metrics().failed();
        long[] prev = previous.put(env.id(), new long[]{total, now});
        double qps = 0;
        if (prev != null && now > prev[1]) {
            qps = Math.max(0, (total - prev[0]) * 1000.0 / (now - prev[1]));
        }
        return new MetricsSnapshot(env.id(), env.metrics().replayed(), env.metrics().failed(),
                env.metrics().errorRate(), qps, env.metrics().lastEventAt(), now);
    }
}
