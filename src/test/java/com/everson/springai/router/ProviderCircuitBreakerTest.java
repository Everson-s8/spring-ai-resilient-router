package com.everson.springai.router;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ProviderCircuitBreakerTest {

    @Test
    void opensImmediatelyOnQuotaOrRateLimitAndClosesAfterCooldown() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-16T12:00:00Z"));
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override
            public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override
            public Instant instant() { return now.get(); }
        };

        ProviderCircuitBreaker cb = new ProviderCircuitBreaker(Duration.ofMinutes(5), 3, clock);
        assertThat(cb.isOpen("openai")).isFalse();

        ProviderCircuitBreaker.ProviderState state = cb.recordFailure(
                "openai",
                new RuntimeException("HTTP 429: You have hit your usage limit")
        );
        assertThat(state.open()).isTrue();
        assertThat(cb.isOpen("openai")).isTrue();

        // Advance past 5-minute cooldown
        now.set(now.get().plus(Duration.ofMinutes(6)));
        assertThat(cb.isOpen("openai")).isFalse();
        assertThat(cb.getState("openai").consecutiveFailures()).isZero();
    }

    @Test
    void opensNonQuotaErrorsOnlyAfterFailureThreshold() {
        ProviderCircuitBreaker cb = new ProviderCircuitBreaker(Duration.ofMinutes(5), 2);
        cb.recordFailure("gemini", new IllegalStateException("malformed payload"));
        assertThat(cb.isOpen("gemini")).isFalse();

        cb.recordFailure("gemini", new IllegalStateException("malformed payload again"));
        assertThat(cb.isOpen("gemini")).isTrue();

        cb.recordSuccess("gemini");
        assertThat(cb.isOpen("gemini")).isFalse();
    }
}
