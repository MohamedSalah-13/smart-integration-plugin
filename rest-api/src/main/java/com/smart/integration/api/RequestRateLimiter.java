package com.smart.integration.api;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Counts requests per application in fixed one-minute windows. A window opens on the application's
 * first request and resets one minute later. Only configured applications are counted, so the map stays bounded.
 */
final class RequestRateLimiter {
    private static final long WINDOW_NANOS = Duration.ofMinutes(1).toNanos();

    /** A zero retryAfterSeconds means the request may proceed. */
    record Decision(long retryAfterSeconds, boolean firstRejectionInWindow) {
        boolean allowed() {
            return retryAfterSeconds == 0;
        }
    }

    private record Window(long start, int requests, boolean rejected) {}

    private final int requestsPerMinute;
    private final LongSupplier nanoTime;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    RequestRateLimiter(int requestsPerMinute, LongSupplier nanoTime) {
        if (requestsPerMinute < 1) {
            throw new IllegalArgumentException("requestsPerMinute must be at least 1");
        }
        this.requestsPerMinute = requestsPerMinute;
        this.nanoTime = nanoTime;
    }

    Decision request(String app) {
        long now = nanoTime.getAsLong();
        Decision[] decision = {new Decision(0, false)};
        windows.compute(app, (id, window) -> {
            if (window == null || now - window.start() >= WINDOW_NANOS) {
                return new Window(now, 1, false);
            }
            if (window.requests() < requestsPerMinute) {
                return new Window(window.start(), window.requests() + 1, false);
            }
            long remainingNanos = WINDOW_NANOS - (now - window.start());
            long seconds = Math.max(1, Duration.ofNanos(remainingNanos).plusNanos(999_999_999).toSeconds());
            decision[0] = new Decision(seconds, !window.rejected());
            return new Window(window.start(), window.requests(), true);
        });
        return decision[0];
    }
}
