# spring-ai-resilient-router

Production resilience primitives for **Spring Boot 3.4 + Spring AI 1.0**:
- **Multi-provider fallback chain (`ResilientRoutingChatModel`)** implementing Spring AI's `ChatModel` (e.g., OpenAI -> Gemini -> Anthropic -> Ollama).
- **Quota & HTTP 429 Circuit Breaker (`ProviderCircuitBreaker`)** that opens immediately on rate limits / usage quotas, skips unhealthy providers during cooldown, and recovers automatically.
- **Outbound Secret Guardrail (`SecretGuardrailAdvisor`)** implementing Spring AI's `CallAdvisor` to redact or block PEM private keys, GitHub/OpenAI/Anthropic/Google/Bot tokens before prompts leave your JVM.
- **Micrometer Observability** out of the box (`spring.ai.router.requests`, `spring.ai.router.fallbacks`, `spring.ai.router.circuit.opened`, `spring.ai.router.circuit.skipped`, `spring.ai.router.latency`).

```
ChatClient (+ SecretGuardrailAdvisor)
        │
        ▼
ResilientRoutingChatModel
  ├── 1. primary   (skipped if circuit open) ──► 429 / quota ──► opens cooldown
  ├── 2. secondary (fallback automatically)  ──► Micrometer metrics
  └── 3. local     (final resilient tier)
```

## Quickstart

### 1. Configure `application.yml`

```yaml
spring:
  ai:
    resilient-router:
      cooldown: 5m
      failure-threshold: 2
      guardrail-mode: REDACT # REDACT or BLOCK
```

### 2. Wire your fallback chain

```java
@Bean
ResilientRoutingChatModel resilientChatModel(
        @Qualifier("openAiChatModel") ChatModel primary,
        @Qualifier("ollamaChatModel") ChatModel fallback,
        ProviderCircuitBreaker circuitBreaker,
        MeterRegistry meterRegistry
) {
    return new ResilientRoutingChatModel(
            List.of(
                    new NamedChatModel("openai", primary),
                    new NamedChatModel("ollama", fallback)
            ),
            circuitBreaker,
            meterRegistry
    );
}
```

### 3. Attach `SecretGuardrailAdvisor` to `ChatClient`

```java
ChatClient client = ChatClient.builder(resilientChatModel)
        .defaultAdvisors(secretGuardrailAdvisor)
        .build();
```

## Running Tests

```bash
mvn test
```

## License

MIT License — Copyright (c) 2026 Everson Menezes Santos.
