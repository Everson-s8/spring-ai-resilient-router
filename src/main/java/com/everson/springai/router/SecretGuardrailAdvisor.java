package com.everson.springai.router;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Spring AI CallAdvisor that prevents accidental leakage of API keys, private keys,
 * and credentials to outbound LLM providers. Supports REDACT and BLOCK modes.
 */
public class SecretGuardrailAdvisor implements CallAdvisor {

    public enum Mode {
        REDACT,
        BLOCK
    }

    public static class SecretLeakBlockedException extends RuntimeException {
        private final List<String> findings;

        public SecretLeakBlockedException(List<String> findings) {
            super("Outbound LLM request blocked by SecretGuardrailAdvisor: " + String.join(", ", findings));
            this.findings = List.copyOf(findings);
        }

        public List<String> getFindings() {
            return findings;
        }
    }

    private record SecretRule(String label, Pattern pattern) {}

    private static final List<SecretRule> RULES = List.of(
            new SecretRule("PEM_PRIVATE_KEY", Pattern.compile("-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----")),
            new SecretRule("GITHUB_TOKEN", Pattern.compile("\\b(gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\\b")),
            new SecretRule("OPENAI_OR_ANTHROPIC_KEY", Pattern.compile("\\b(sk-[A-Za-z0-9_-]{20,}|sk-ant-[A-Za-z0-9_-]{20,})\\b")),
            new SecretRule("GOOGLE_API_KEY", Pattern.compile("\\bAIza[0-9A-Za-z\\-_]{30,}\\b")),
            new SecretRule("SLACK_OR_BOT_TOKEN", Pattern.compile("\\b(xox[baprs]-[0-9A-Za-z-]{10,}|\\d{8,10}:AA[0-9A-Za-z_-]{25,})\\b"))
    );

    private final Mode mode;
    private final int order;

    public SecretGuardrailAdvisor(Mode mode) {
        this(mode, 0);
    }

    public SecretGuardrailAdvisor(Mode mode, int order) {
        this.mode = mode == null ? Mode.REDACT : mode;
        this.order = order;
    }

    @Override
    public String getName() {
        return "SecretGuardrailAdvisor";
    }

    @Override
    public int getOrder() {
        return order;
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        Prompt prompt = request.prompt();
        List<String> findings = new ArrayList<>();
        List<Message> sanitizedMessages = new ArrayList<>();
        boolean modified = false;

        for (Message msg : prompt.getInstructions()) {
            String text = msg.getText();
            if (text == null || text.isEmpty()) {
                sanitizedMessages.add(msg);
                continue;
            }
            String cleaned = inspectAndRedact(text, findings);
            if (!cleaned.equals(text)) {
                modified = true;
                sanitizedMessages.add(cloneWithText(msg, cleaned));
            } else {
                sanitizedMessages.add(msg);
            }
        }

        if (!findings.isEmpty() && mode == Mode.BLOCK) {
            throw new SecretLeakBlockedException(findings);
        }

        if (!modified) {
            return chain.nextCall(request);
        }

        Prompt sanitizedPrompt = new Prompt(sanitizedMessages, prompt.getOptions());
        ChatClientRequest updated = ChatClientRequest.builder()
                .prompt(sanitizedPrompt)
                .context(request.context())
                .build();
        return chain.nextCall(updated);
    }

    public String redactText(String input) {
        if (input == null || input.isEmpty()) {
            return input;
        }
        return inspectAndRedact(input, new ArrayList<>());
    }

    public List<String> detectFindings(String input) {
        List<String> findings = new ArrayList<>();
        if (input != null && !input.isEmpty()) {
            inspectAndRedact(input, findings);
        }
        return findings;
    }

    private String inspectAndRedact(String text, List<String> findings) {
        String current = text;
        for (SecretRule rule : RULES) {
            if (rule.pattern().matcher(current).find()) {
                if (!findings.contains(rule.label())) {
                    findings.add(rule.label());
                }
                current = rule.pattern().matcher(current).replaceAll("[REDACTED:" + rule.label() + "]");
            }
        }
        return current;
    }

    private Message cloneWithText(Message original, String text) {
        if (original instanceof UserMessage) {
            return new UserMessage(text);
        }
        if (original instanceof SystemMessage) {
            return new SystemMessage(text);
        }
        return new UserMessage(text);
    }
}
