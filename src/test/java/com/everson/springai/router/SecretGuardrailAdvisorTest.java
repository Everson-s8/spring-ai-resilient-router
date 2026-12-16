package com.everson.springai.router;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretGuardrailAdvisorTest {

    @Test
    void redactsSecretsInRedactModeBeforeForwarding() {
        SecretGuardrailAdvisor advisor = new SecretGuardrailAdvisor(SecretGuardrailAdvisor.Mode.REDACT);
        AtomicReference<String> forwarded = new AtomicReference<>();

        CallAdvisorChain chain = new CallAdvisorChain() {
            @Override
            public ChatClientResponse nextCall(ChatClientRequest request) {
                forwarded.set(request.prompt().getContents());
                return ChatClientResponse.builder().build();
            }

            @Override
            public java.util.List<org.springframework.ai.chat.client.advisor.api.CallAdvisor> getCallAdvisors() {
                return java.util.List.of();
            }
        };

        String fakeGh = "ghp_" + "1234567890abcdefghij123456";
        String fakeKey = "sk-proj-" + "abcdefghijklmnopqrstuvwxyz1234";
        String unsafePrompt = "Debug token " + fakeGh + " and key " + fakeKey;
        ChatClientRequest req = ChatClientRequest.builder()
                .prompt(new Prompt(unsafePrompt))
                .build();

        advisor.adviseCall(req, chain);

        assertThat(forwarded.get())
                .doesNotContain("ghp_1234567890")
                .doesNotContain("sk-proj-abcdef")
                .contains("[REDACTED:GITHUB_TOKEN]")
                .contains("[REDACTED:OPENAI_OR_ANTHROPIC_KEY]");
    }

    @Test
    void blocksRequestInBlockModeWhenSecretDetected() {
        SecretGuardrailAdvisor advisor = new SecretGuardrailAdvisor(SecretGuardrailAdvisor.Mode.BLOCK);
        String fakeGoogle = "AIza" + "SyD1234567890123456789012345678901234";
        ChatClientRequest req = ChatClientRequest.builder()
                .prompt(new Prompt("Use " + fakeGoogle))
                .build();

        CallAdvisorChain neverCalled = new CallAdvisorChain() {
            @Override
            public ChatClientResponse nextCall(ChatClientRequest request) {
                throw new AssertionError("Should not forward blocked request");
            }

            @Override
            public java.util.List<org.springframework.ai.chat.client.advisor.api.CallAdvisor> getCallAdvisors() {
                return java.util.List.of();
            }
        };

        assertThatThrownBy(() -> advisor.adviseCall(req, neverCalled))
                .isInstanceOf(SecretGuardrailAdvisor.SecretLeakBlockedException.class)
                .hasMessageContaining("GOOGLE_API_KEY");
    }
}
