package com.shadowbase.replay;

import com.shadowbase.replay.Records.ColumnUsage;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Counts how often each production column is touched by live traffic.
 * The migration analyzer uses it to warn about dropping "hot" columns.
 */
@Component
public class ColumnUsageTracker {

    private final Map<String, LongAdder> counts = new ConcurrentHashMap<>();

    public void record(String table, Collection<String> columns) {
        for (String c : columns) {
            counts.computeIfAbsent(key(table, c), k -> new LongAdder()).increment();
        }
    }

    public long count(String table, String column) {
        LongAdder a = counts.get(key(table, column));
        return a == null ? 0 : a.sum();
    }

    public long tableCount(String table) {
        String prefix = table.toLowerCase(Locale.ROOT) + ".";
        return counts.entrySet().stream()
                .filter(e -> e.getKey().startsWith(prefix))
                .mapToLong(e -> e.getValue().sum())
                .sum();
    }

    public List<ColumnUsage> top(int n) {
        return counts.entrySet().stream()
                .map(e -> {
                    int dot = e.getKey().indexOf('.');
                    return new ColumnUsage(e.getKey().substring(0, dot), e.getKey().substring(dot + 1), e.getValue().sum());
                })
                .sorted(Comparator.comparingLong(ColumnUsage::count).reversed())
                .limit(n)
                .toList();
    }

    public void reset() {
        counts.clear();
    }

    private static String key(String table, String column) {
        return table.toLowerCase(Locale.ROOT) + "." + column.toLowerCase(Locale.ROOT);
    }
}
