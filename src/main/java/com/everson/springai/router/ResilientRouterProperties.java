package com.everson.springai.router;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "spring.ai.resilient-router")
public class ResilientRouterProperties {

    private Duration cooldown = Duration.ofMinutes(5);
    private int failureThreshold = 2;
    private SecretGuardrailAdvisor.Mode guardrailMode = SecretGuardrailAdvisor.Mode.REDACT;

    public Duration getCooldown() {
        return cooldown;
    }

    public void setCooldown(Duration cooldown) {
        this.cooldown = cooldown;
    }

    public int getFailureThreshold() {
        return failureThreshold;
    }

    public void setFailureThreshold(int failureThreshold) {
        this.failureThreshold = failureThreshold;
    }

    public SecretGuardrailAdvisor.Mode getGuardrailMode() {
        return guardrailMode;
    }

    public void setGuardrailMode(SecretGuardrailAdvisor.Mode guardrailMode) {
        this.guardrailMode = guardrailMode;
    }
}
