package com.shadowbase.replay;

import java.util.concurrent.atomic.AtomicLong;

/** Thread-safe counters for one shadow environment. */
public class ReplayMetrics {

    private final AtomicLong replayed = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private volatile long lastEventAt;

    public void success() {
        replayed.incrementAndGet();
        lastEventAt = System.currentTimeMillis();
    }

    public void failure() {
        failed.incrementAndGet();
        lastEventAt = System.currentTimeMillis();
    }

    public long replayed() { return replayed.get(); }

    public long failed() { return failed.get(); }

    public long lastEventAt() { return lastEventAt; }

    public double errorRate() {
        long total = replayed.get() + failed.get();
        return total == 0 ? 0.0 : (double) failed.get() / total;
    }

    public void reset() {
        replayed.set(0);
        failed.set(0);
        lastEventAt = 0;
    }
}
