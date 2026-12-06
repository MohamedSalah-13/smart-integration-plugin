package com.smart.integration.api;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestRateLimiterTest {
    private final AtomicLong clock = new AtomicLong();
    private final RequestRateLimiter limiter = new RequestRateLimiter(2, clock::get);

    @Test
    void rejectsRequestsOverTheLimitUntilTheWindowResets() {
        assertThat(limiter.request("orders").allowed()).isTrue();
        advance(Duration.ofSeconds(10));
        assertThat(limiter.request("orders").allowed()).isTrue();

        var first = limiter.request("orders");
        assertThat(first.allowed()).isFalse();
        assertThat(first.retryAfterSeconds()).isEqualTo(50);
        assertThat(first.firstRejectionInWindow()).isTrue();

        advance(Duration.ofMillis(49_500));
        var second = limiter.request("orders");
        assertThat(second.retryAfterSeconds()).isEqualTo(1);
        assertThat(second.firstRejectionInWindow()).isFalse();

        advance(Duration.ofMillis(500));
        assertThat(limiter.request("orders").allowed()).isTrue();
        assertThat(limiter.request("orders").allowed()).isTrue();
        assertThat(limiter.request("orders").firstRejectionInWindow()).isTrue();
    }

    @Test
    void countsEachApplicationSeparately() {
        limiter.request("orders");
        limiter.request("orders");
        assertThat(limiter.request("orders").allowed()).isFalse();
        assertThat(limiter.request("support").allowed()).isTrue();
    }

    @Test
    void requiresAPositiveLimit() {
        assertThatThrownBy(() -> new RequestRateLimiter(0, clock::get)).isInstanceOf(IllegalArgumentException.class);
    }

    private void advance(Duration duration) {
        clock.addAndGet(duration.toNanos());
    }
}
