package com.everson.springai.router;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Per-provider circuit breaker tailored for LLM quota, HTTP 429 rate limits, and transient outages.
 */
public class ProviderCircuitBreaker {

    private static final Pattern TRANSIENT_OR_QUOTA_PATTERN = Pattern.compile(
            "(429|rate[_\\s-]?limit|usage\\s+limit|quota|insufficient_quota|too\\s+many\\s+requests|"
                    + "overloaded|503|529|service\\s+unavailable|timed?\\s*out|connection\\s+reset)",
            Pattern.CASE_INSENSITIVE
    );

    public record ProviderState(
            String provider,
            boolean open,
            int consecutiveFailures,
            Instant cooldownUntil,
            String lastError
    ) {}

    private final Duration cooldownDuration;
    private final int failureThreshold;
    private final Clock clock;
    private final Map<String, ProviderState> states = new ConcurrentHashMap<>();

    public ProviderCircuitBreaker(Duration cooldownDuration, int failureThreshold) {
        this(cooldownDuration, failureThreshold, Clock.systemUTC());
    }

    public ProviderCircuitBreaker(Duration cooldownDuration, int failureThreshold, Clock clock) {
        this.cooldownDuration = cooldownDuration == null ? Duration.ofMinutes(5) : cooldownDuration;
        this.failureThreshold = Math.max(1, failureThreshold);
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public boolean isOpen(String provider) {
        ProviderState state = states.get(provider);
        if (state == null || !state.open()) {
            return false;
        }
        if (state.cooldownUntil() != null && !clock.instant().isBefore(state.cooldownUntil())) {
            states.put(provider, new ProviderState(provider, false, 0, null, null));
            return false;
        }
        return true;
    }

    public ProviderState getState(String provider) {
        isOpen(provider); // refresh expired cooldown
        return states.getOrDefault(provider, new ProviderState(provider, false, 0, null, null));
    }

    public void recordSuccess(String provider) {
        states.put(provider, new ProviderState(provider, false, 0, null, null));
    }

    public ProviderState recordFailure(String provider, Throwable error) {
        String msg = extractMessage(error);
        boolean quotaError = isQuotaOrTransient(error);
        ProviderState prev = states.getOrDefault(provider, new ProviderState(provider, false, 0, null, null));
        int failures = prev.consecutiveFailures() + 1;
        // Quota / 429 opens the circuit immediately to avoid burning retries against a rate-limited provider.
        boolean shouldOpen = quotaError || failures >= failureThreshold;
        Instant until = shouldOpen ? clock.instant().plus(cooldownDuration) : null;
        ProviderState next = new ProviderState(provider, shouldOpen, failures, until, msg);
        states.put(provider, next);
        return next;
    }

    public void reset(String provider) {
        states.remove(provider);
    }

    public static boolean isQuotaOrTransient(Throwable error) {
        Throwable cursor = error;
        int depth = 0;
        while (cursor != null && depth < 6) {
            String msg = cursor.getMessage();
            if (msg != null && TRANSIENT_OR_QUOTA_PATTERN.matcher(msg).find()) {
                return true;
            }
            cursor = cursor.getCause();
            depth++;
        }
        return false;
    }

    private static String extractMessage(Throwable error) {
        if (error == null) {
            return "unknown error";
        }
        String msg = error.getMessage();
        if (msg == null || msg.isBlank()) {
            return error.getClass().getSimpleName();
        }
        return msg.length() > 240 ? msg.substring(0, 240) : msg;
    }
}
