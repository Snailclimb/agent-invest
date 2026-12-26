package com.agentinvest.config;

import io.github.resilience4j.retry.RetryRegistry;
import io.agentscope.extensions.model.openai.exception.OpenAIException;
import io.agentscope.core.model.transport.HttpTransportException;
import io.github.resilience4j.springboot.retry.autoconfigure.RetryAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

class LlmRetryConfigurationTest {
    @Test
    void actualYamlKeepsRegisteredProvidersAndNewProviderPoliciesExplicit() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(RetryAutoConfiguration.class))
                .withInitializer(context -> {
                    try {
                        new YamlPropertySourceLoader().load("actual-app", new ClassPathResource("application.yml"))
                                .forEach(source -> context.getEnvironment().getPropertySources().addLast(source));
                    } catch (IOException ex) { throw new IllegalStateException(ex); }
                }).run(context -> {
                    assertThat(context).hasNotFailed();
                    var registry = context.getBean(RetryRegistry.class);
                    for (String provider : new String[]{"deepseek", "openai", "glm"}) {
                        var registered = registry.retry(provider);
                        assertThat(registry.retry(provider, "llm-critical")).isSameAs(registered);
                        assertThat(registered.getRetryConfig().getMaxAttempts()).isEqualTo(3);
                        assertPolicy(registered.getRetryConfig().getExceptionPredicate());
                    }
                    var critical = registry.retry("new-critical", "llm-critical");
                    assertThat(critical.getRetryConfig().getMaxAttempts()).isEqualTo(2);
                    assertPolicy(critical.getRetryConfig().getExceptionPredicate());
                    var normal = registry.retry("new-normal", "llm-default");
                    assertThat(normal.getRetryConfig().getMaxAttempts()).isEqualTo(3);
                    assertPolicy(normal.getRetryConfig().getExceptionPredicate());
                });
    }
    private void assertPolicy(java.util.function.Predicate<Throwable> predicate) {
        assertThat(predicate.test(new IOException())).isTrue();
        assertThat(predicate.test(new TimeoutException())).isTrue();
        assertThat(predicate.test(new IllegalArgumentException())).isFalse();
        assertThat(predicate.test(new RuntimeException(new IOException()))).isFalse();
        assertThat(predicate.test(new OpenAIException("transient", 503, ""))).isTrue();
        assertThat(predicate.test(new OpenAIException("rate limited", 429, ""))).isTrue();
        assertThat(predicate.test(new OpenAIException("stream", new HttpTransportException("read", new IOException())))).isTrue();
        assertThat(predicate.test(new OpenAIException("auth", 401, ""))).isFalse();
        assertThat(predicate.test(new OpenAIException("invalid", 400, ""))).isFalse();
        assertThat(predicate.test(new OpenAIException("parse", new IllegalArgumentException()))).isFalse();
    }
}
