package de.pecus.api.limits;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

/**
 * Counts requests per key in fixed time windows, in memory. The number of keys
 * is bounded: once full, further keys share one allowance until windows expire.
 */
public class FixedWindowLimiter {

    private static final int MAX_KEYS = 10_000;
    private static final String OVERFLOW = "overflow";

    private static final class Window {
        private long start;
        private int count;
    }

    private final int limit;
    private final long windowMillis;
    private final Clock clock;
    private final Map<String, Window> windows = new HashMap<>();

    public FixedWindowLimiter(int limit, long windowMillis, Clock clock) {
        this.limit = limit;
        this.windowMillis = windowMillis;
        this.clock = clock;
    }

    /** Takes one request from the key's allowance: 0 if granted, else the seconds to wait. */
    public synchronized long tryAcquire(String key) {
        long now = clock.millis();
        Window window = windows.get(key);
        if (window == null) {
            if (windows.size() >= MAX_KEYS) {
                windows.values().removeIf(w -> now - w.start >= windowMillis);
                if (windows.size() >= MAX_KEYS) {
                    key = OVERFLOW;
                }
            }
            window = windows.computeIfAbsent(key, k -> {
                Window created = new Window();
                created.start = now;
                return created;
            });
        }
        if (now - window.start >= windowMillis) {
            window.start = now;
            window.count = 0;
        }
        if (window.count < limit) {
            window.count++;
            return 0;
        }
        return Math.max(1, (window.start + windowMillis - now + 999) / 1000);
    }
}
