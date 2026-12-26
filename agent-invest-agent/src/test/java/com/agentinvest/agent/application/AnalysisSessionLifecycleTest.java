package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnalysisSessionLifecycleTest {

    @Test
    void publishesTerminalLifecycleAsOneConsistentSnapshot() {
        AnalysisSession session = session("meeting-lifecycle");

        session.start();
        session.fail("provider unavailable");

        AnalysisSession.LifecycleSnapshot snapshot = session.getLifecycleSnapshot();
        assertThat(snapshot.status()).isEqualTo(AnalysisSession.SessionStatus.FAILED);
        assertThat(snapshot.startedAt()).isNotNull();
        assertThat(snapshot.completedAt()).isNotNull();
        assertThat(snapshot.errorMessage()).isEqualTo("provider unavailable");
    }

    @Test
    void replaysOnlyMissingMessagesAndCanReplayTerminalSessionAgain() {
        AnalysisSession session = session("meeting-replay");
        session.broadcast(AgentMessage.streamOutput(AgentRole.RESEARCHER, null, "固定A"));
        session.broadcast(AgentMessage.streamOutput(AgentRole.RESEARCHER, null, "固定B"));
        session.broadcast(AgentMessage.finalAnswer(AgentRole.PORTFOLIO_MANAGER, "最终结论"));
        session.complete();
        session.broadcast(AgentMessage.complete());

        List<AgentMessage> firstResume = new ArrayList<>();
        List<AgentMessage> repeatedResume = new ArrayList<>();
        session.subscribeAndReplay(1, firstResume::add);
        session.subscribeAndReplay(1, repeatedResume::add);

        assertThat(firstResume).extracting(AgentMessage::getContent)
                .containsExactly("固定B", "最终结论", null);
        assertThat(firstResume).extracting(AgentMessage::getSequence).containsExactly(2L, 3L, 4L);
        assertThat(repeatedResume).extracting(AgentMessage::getSequence).containsExactly(2L, 3L, 4L);
        assertThat(firstResume.get(1).isContentOverride()).isTrue();
    }

    @Test
    void replayAndConcurrentBroadcastAreOrderedWithoutGaps() throws Exception {
        AnalysisSession session = session("meeting-concurrent");
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "A"));
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "B"));
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "C"));
        List<Long> received = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch replaying = new CountDownLatch(1);
        CountDownLatch continueReplay = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var resume = executor.submit(() -> session.subscribeAndReplay(1, message -> {
                received.add(message.getSequence());
                if (message.getSequence() == 2) {
                    replaying.countDown();
                    try {
                        assertThat(continueReplay.await(5, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                }
            }));
            assertThat(replaying.await(5, TimeUnit.SECONDS)).isTrue();
            var live = executor.submit(() -> session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "D")));
            continueReplay.countDown();
            resume.get(5, TimeUnit.SECONDS);
            live.get(5, TimeUnit.SECONDS);
            assertThat(received).containsExactly(2L, 3L, 4L);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void rejectsCursorOutsideSessionHistory() {
        AnalysisSession session = session("meeting-cursor");
        session.broadcast(AgentMessage.complete());
        assertThatThrownBy(() -> session.subscribeAndReplay(-1, ignored -> { }))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> session.subscribeAndReplay(2, ignored -> { }))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void boundedHistoryRejectsExpiredCursorAndRetainsRecentSuffix() {
        var context = AnalysisContext.builder().sessionId("bounded").build();
        var session = new AnalysisSession(context, 2, 100, java.time.Duration.ofMinutes(1), java.time.Clock.systemUTC());
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "A"));
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "B"));
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "C"));
        assertThatThrownBy(() -> session.subscribeAndReplay(0, ignored -> {}))
                .isInstanceOf(AnalysisSession.ReplayExpiredException.class);
        List<String> received = new ArrayList<>();
        session.subscribeAndReplay(1, message -> received.add(message.getContent()));
        assertThat(received).containsExactly("B", "C");
    }

    @Test
    void characterLimitAndTimeLimitAreEnforcedEvenWithoutNewEvents() {
        var clock = org.mockito.Mockito.mock(java.time.Clock.class);
        org.mockito.Mockito.when(clock.millis()).thenReturn(1000L);
        var session = new AnalysisSession(AnalysisContext.builder().sessionId("limits").build(),
                20, 3, java.time.Duration.ofSeconds(1), clock);
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "AB"));
        session.broadcast(AgentMessage.reasoning(AgentRole.RESEARCHER, "CD"));
        assertThatThrownBy(() -> session.validateReplayCursor(0)).isInstanceOf(AnalysisSession.ReplayExpiredException.class);
        session.validateReplayCursor(1);
        org.mockito.Mockito.when(clock.millis()).thenReturn(2000L);
        assertThatThrownBy(() -> session.validateReplayCursor(1)).isInstanceOf(AnalysisSession.ReplayExpiredException.class);
        session.validateReplayCursor(2);
    }

    @Test
    void snapshotIsIndependentOfCallerAndSubscriberMutation() {
        var session = session("immutable");
        var message = AgentMessage.agentOutput(AgentRole.RESEARCHER, "original");
        session.addSubscriber(event -> event.setContent("subscriber mutation"));
        session.broadcast(message);
        message.setContent("caller mutation");
        List<AgentMessage> received = new ArrayList<>();
        session.subscribeAndReplay(0, received::add);
        assertThat(received.getFirst().getContent()).isEqualTo("original");
        assertThat(message.getSequence()).isZero();
    }

    @Test
    void closingOneObserverDoesNotAffectAnotherAndTerminalCleansAllObservers() {
        var session = session("observers");
        List<Long> first = new ArrayList<>();
        List<Long> second = new ArrayList<>();
        java.util.function.Consumer<AgentMessage> observer = message -> first.add(message.getSequence());
        session.subscribeAndReplay(0, observer);
        session.subscribeAndReplay(0, message -> second.add(message.getSequence()));
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "A"));
        session.removeSubscriber(observer);
        session.broadcast(AgentMessage.error(AgentRole.SENTIMENT_ANALYST, "role failure"));
        session.broadcast(AgentMessage.complete());
        session.broadcast(AgentMessage.agentOutput(AgentRole.RESEARCHER, "late output"));
        assertThat(first).containsExactly(1L);
        assertThat(second).containsExactly(1L, 2L, 3L);
        assertThat(session.getSubscribers()).isEmpty();
        assertThat(session.subscribeAndReplay(3, ignored -> {})).isTrue();
        assertThat(session.getSubscribers()).isEmpty();
    }

    private AnalysisSession session(String id) {
        return new AnalysisSession(AnalysisContext.builder().sessionId(id).build());
    }
}
