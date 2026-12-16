package com.everson.springai.router;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@EnableConfigurationProperties(ResilientRouterProperties.class)
public class ResilientRouterAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public ProviderCircuitBreaker providerCircuitBreaker(ResilientRouterProperties props) {
        return new ProviderCircuitBreaker(props.getCooldown(), props.getFailureThreshold());
    }

    @Bean
    @ConditionalOnMissingBean
    public SecretGuardrailAdvisor secretGuardrailAdvisor(ResilientRouterProperties props) {
        return new SecretGuardrailAdvisor(props.getGuardrailMode());
    }
}
