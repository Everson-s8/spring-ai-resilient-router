package com.everson.springai.router;

import com.everson.springai.router.ResilientRoutingChatModel.AllProvidersExhaustedException;
import com.everson.springai.router.ResilientRoutingChatModel.NamedChatModel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ResilientRoutingChatModelTest {

    private static ChatModel stubModel(String reply) {
        return prompt -> new ChatResponse(List.of(new Generation(new AssistantMessage(reply))));
    }

    @Test
    void fallsBackOnQuotaErrorSkipsOpenedCircuitAndRecordsMetrics() {
        AtomicInteger primaryCalls = new AtomicInteger();
        ChatModel primary = prompt -> {
            primaryCalls.incrementAndGet();
            throw new RuntimeException("HTTP 429 rate_limit_exceeded");
        };
        ChatModel secondary = stubModel("handled-by-secondary");

        ProviderCircuitBreaker cb = new ProviderCircuitBreaker(Duration.ofMinutes(5), 2);
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        ResilientRoutingChatModel router = new ResilientRoutingChatModel(
                List.of(new NamedChatModel("primary", primary), new NamedChatModel("secondary", secondary)),
                cb,
                metrics
        );

        // 1st call: primary fails with 429 -> opens circuit -> falls back to secondary
        ChatResponse first = router.call(new Prompt("hello"));
        assertThat(first.getResult().getOutput().getText()).isEqualTo("handled-by-secondary");
        assertThat(primaryCalls.get()).isEqualTo(1);
        assertThat(cb.isOpen("primary")).isTrue();
        assertThat(metrics.counter("spring.ai.router.fallbacks", "from", "primary", "to", "secondary").count())
                .isEqualTo(1.0);

        // 2nd call: primary is skipped immediately without being invoked
        ChatResponse second = router.call(new Prompt("hello again"));
        assertThat(second.getResult().getOutput().getText()).isEqualTo("handled-by-secondary");
        assertThat(primaryCalls.get()).isEqualTo(1);
        assertThat(metrics.counter("spring.ai.router.circuit.skipped", "provider", "primary").count())
                .isEqualTo(1.0);
    }

    @Test
    void throwsAllProvidersExhaustedWhenEntireChainFails() {
        ChatModel failing = prompt -> {
            throw new RuntimeException("503 service unavailable");
        };
        ResilientRoutingChatModel router = new ResilientRoutingChatModel(
                List.of(new NamedChatModel("p1", failing), new NamedChatModel("p2", failing)),
                new ProviderCircuitBreaker(Duration.ofMinutes(1), 1),
                new SimpleMeterRegistry()
        );

        assertThatThrownBy(() -> router.call(new Prompt("ping")))
                .isInstanceOf(AllProvidersExhaustedException.class)
                .hasMessageContaining("p1")
                .hasMessageContaining("p2");
    }
}
