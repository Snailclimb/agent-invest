package com.agentinvest.agent.infrastructure.llm;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.*;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class LLMSmartRoutingServiceTest {
    @Test void highLatencyDoesNotPermanentlyExcludeProviderAndOldSamplesExpire() {
        var clock = new MutableClock();
        var router = new LLMSmartRoutingService(CircuitBreakerRegistry.ofDefaults(), clock);
        router.registerModel("provider", "model");
        router.recordSuccess("provider", 90000);
        assertThat(router.isProviderHealthy("provider")).isTrue();
        assertThat(router.selectBestProvider(Set.of("provider"), null, false)).isEqualTo("provider");
        assertThat(router.getProviderLatency("provider")).isEqualTo(90000);
        clock.time += 300001;
        assertThat(router.getProviderLatency("provider")).isEqualTo(Long.MAX_VALUE);
        router.recordSuccess("provider", 500);
        assertThat(router.getProviderLatency("provider")).isEqualTo(500);
        router.registerModel("provider", "other-model");
        assertThat(router.getProviderLatency("provider")).isEqualTo(Long.MAX_VALUE);
        assertThat(router.getProviderStatus("provider").modelTier()).isEqualTo("UNKNOWN");
        assertThat(router.getProviderStatus("provider").costWeight()).isNull();
    }
    @Test void declaredMetadataIsModelSpecificAndCircuitOpenStillExcludes() {
        var registry = CircuitBreakerRegistry.ofDefaults();
        var router = new LLMSmartRoutingService(registry);
        var metadata = new ModelRoutingMetadata();
        var entry = new ModelRoutingMetadata.Entry();
        entry.setTier(LLMSmartRoutingService.ModelTier.STRONG);
        entry.setCostWeight(0.1);
        metadata.getModels().put("a/strong", entry);
        org.springframework.test.util.ReflectionTestUtils.setField(router, "modelMetadata", metadata);
        router.registerModel("a", "strong");
        router.registerModel("b", "unknown");
        assertThat(router.selectBestProvider(Set.of("b", "a"), com.agentinvest.agent.core.model.AgentRole.RESEARCHER, false)).isEqualTo("a");
        registry.circuitBreaker("a").transitionToOpenState();
        assertThat(router.selectBestProvider(Set.of("a", "b"), null, false)).isEqualTo("b");
        assertThatThrownBy(() -> entry.setCostWeight(Double.NaN)).isInstanceOf(IllegalArgumentException.class);
    }
    private static class MutableClock extends Clock {
        long time = 1000;
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return Instant.ofEpochMilli(time); }
    }
}
