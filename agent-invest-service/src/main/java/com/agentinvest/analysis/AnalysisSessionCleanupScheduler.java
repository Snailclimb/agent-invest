package com.agentinvest.analysis;

import com.agentinvest.common.monitor.RuntimeObservations;
import com.agentinvest.common.monitor.RuntimeObservations.Signal;
import com.agentinvest.common.monitor.RuntimeObservations.Outcome;

import com.agentinvest.agent.application.AgentOrchestrator;
import lombok.RequiredArgsConstructor;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AnalysisSessionCleanupScheduler {
    private RuntimeObservations observations;
    @org.springframework.beans.factory.annotation.Autowired
    void setObservations(RuntimeObservations observations) { this.observations = observations; }

    private final AnalysisSessionDomainService sessions;
    private final AgentOrchestrator orchestrator;
    private final ObjectProvider<MeterRegistry> meters;

    @Scheduled(fixedDelayString = "${app.analysis.session-cleanup-interval-ms:60000}")
    public void cleanup() {
        var observation = observations == null ? null : observations.start(Signal.CLEANUP);
        Outcome status = Outcome.SUCCESS;
        try {
            try {
                var abandoned = sessions.expireRunningSessions();
                meters.ifAvailable(registry -> registry.counter("analysis.session.abandoned").increment(abandoned.size()));
                for (String id : abandoned) {
                    var running = orchestrator.getSession(id);
                    if (running != null) {
                        running.fail("分析执行异常中断或超过回收期限");
                        orchestrator.removeSession(running);
                    }
                }
                var expired = sessions.expireCreatedSessions();
                meters.ifAvailable(registry -> registry.counter("analysis.session.expired").increment(expired.size()));
                for (String sessionId : expired) {
                    orchestrator.expireCreatedSession(sessionId);
                }
            } catch (RuntimeException ex) {
                status = Outcome.FAILED;
                meters.ifAvailable(registry -> registry.counter("analysis.session.cleanup.failures").increment());
                log.error("analysis_created_cleanup_failed", ex);
            } finally {
                orchestrator.cleanupExpiredSessions();
            }

        } catch (RuntimeException error) {
            status = Outcome.FAILED;
            throw error;
        } finally {
            if (observation != null) observation.finish(status);
        }
    }
}
