package com.everson.springai.router;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Spring AI ChatModel implementation that routes calls across an ordered fallback chain
 * of providers, skipping providers in circuit-breaker cooldown and recording Micrometer metrics.
 */
public class ResilientRoutingChatModel implements ChatModel {

    public record NamedChatModel(String name, ChatModel delegate) {
        public NamedChatModel {
            Objects.requireNonNull(name, "provider name must not be null");
            Objects.requireNonNull(delegate, "delegate ChatModel must not be null");
        }
    }

    public static class AllProvidersExhaustedException extends RuntimeException {
        private final List<String> attemptedProviders;

        public AllProvidersExhaustedException(String message, List<String> attemptedProviders, Throwable lastCause) {
            super(message, lastCause);
            this.attemptedProviders = List.copyOf(attemptedProviders);
        }

        public List<String> getAttemptedProviders() {
            return attemptedProviders;
        }
    }

    private final List<NamedChatModel> chain;
    private final ProviderCircuitBreaker circuitBreaker;
    private final MeterRegistry meterRegistry;

    public ResilientRoutingChatModel(
            List<NamedChatModel> chain,
            ProviderCircuitBreaker circuitBreaker,
            MeterRegistry meterRegistry
    ) {
        if (chain == null || chain.isEmpty()) {
            throw new IllegalArgumentException("At least one NamedChatModel is required");
        }
        this.chain = List.copyOf(chain);
        this.circuitBreaker = Objects.requireNonNull(circuitBreaker, "circuitBreaker must not be null");
        this.meterRegistry = meterRegistry == null ? new SimpleMeterRegistry() : meterRegistry;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        List<String> attempted = new ArrayList<>();
        Throwable lastError = null;
        String previousFailedProvider = null;

        for (NamedChatModel candidate : chain) {
            String provider = candidate.name();
            if (circuitBreaker.isOpen(provider)) {
                meterRegistry.counter("spring.ai.router.circuit.skipped", "provider", provider).increment();
                continue;
            }

            if (previousFailedProvider != null) {
                meterRegistry.counter(
                        "spring.ai.router.fallbacks",
                        "from", previousFailedProvider,
                        "to", provider
                ).increment();
            }

            attempted.add(provider);
            Timer.Sample sample = Timer.start(meterRegistry);
            try {
                ChatResponse response = candidate.delegate().call(prompt);
                sample.stop(meterRegistry.timer("spring.ai.router.latency", "provider", provider, "outcome", "success"));
                meterRegistry.counter("spring.ai.router.requests", "provider", provider, "outcome", "success").increment();
                circuitBreaker.recordSuccess(provider);
                return response;
            } catch (RuntimeException ex) {
                sample.stop(meterRegistry.timer("spring.ai.router.latency", "provider", provider, "outcome", "error"));
                meterRegistry.counter("spring.ai.router.requests", "provider", provider, "outcome", "error").increment();
                ProviderCircuitBreaker.ProviderState st = circuitBreaker.recordFailure(provider, ex);
                if (st.open()) {
                    meterRegistry.counter("spring.ai.router.circuit.opened", "provider", provider).increment();
                }
                lastError = ex;
                previousFailedProvider = provider;
            }
        }

        throw new AllProvidersExhaustedException(
                "All LLM providers failed or are in cooldown. Attempted: " + attempted,
                attempted,
                lastError
        );
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return chain.get(0).delegate().getDefaultOptions();
    }

    public ProviderCircuitBreaker getCircuitBreaker() {
        return circuitBreaker;
    }

    public List<String> getProviderNames() {
        return chain.stream().map(NamedChatModel::name).toList();
    }
}
