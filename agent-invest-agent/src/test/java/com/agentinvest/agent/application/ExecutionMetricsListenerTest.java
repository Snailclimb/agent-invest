package com.agentinvest.agent.application;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.agentinvest.agent.core.model.AgentRole;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class ExecutionMetricsListenerTest {
    @Test void registeredEventsProduceMetricsWithoutSessionLabels() {
        var meters = new SimpleMeterRegistry();
        var publisher = new ExecutionEventPublisher();
        publisher.registerListeners(List.of(new ExecutionMetricsListener(meters)));
        publisher.publishSessionStart(null);
        publisher.publishAgentStart(AgentRole.RESEARCHER, null);
        publisher.publishAgentError(AgentRole.RESEARCHER, new IllegalStateException());
        assertThat(meters.get("agentinvest.session.lifecycle").tag("phase", "started").counter().count()).isEqualTo(1);
        assertThat(meters.get("agentinvest.agent.lifecycle").tags("role", "RESEARCHER", "phase", "failed").counter().count()).isEqualTo(1);
    }
}
