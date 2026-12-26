package com.agentinvest.notification;

import com.agentinvest.notification.channel.NotificationChannel;
import com.agentinvest.notification.channel.NotificationResult;
import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.event.NotificationEvent;
import com.agentinvest.notification.persistence.NotificationConfigPersistenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.OptimisticLockingFailureException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationDispatcherTest {

    @Mock
    private NotificationChannel channel1;

    @Mock
    private NotificationChannel channel2;

    @Mock
    private NotificationConfigPersistenceService configPersistenceService;

    private NotificationProperties globalDefaults;
    private NotificationEvent testEvent;

    @BeforeEach
    void setUp() {
        globalDefaults = new NotificationProperties();
        globalDefaults.getRetry().setMaxAttempts(3);
        globalDefaults.getRetry().setBackoffDelay(0);
        globalDefaults.getRetry().setBackoffMultiplier(1.0);

        testEvent = new NotificationEvent(
                1L, "session-001", "600519", "贵州茅台",
                "COMPLETED", "看涨", "分析走势",
                LocalDateTime.now()
        );
    }

    private NotificationProperties createEnabledProps() {
        NotificationProperties props = new NotificationProperties();
        props.setEnabled(true);
        props.setRetry(globalDefaults.getRetry());
        return props;
    }

    @Nested
    @DisplayName("Skip scenarios")
    class SkipTests {

        @Test
        @DisplayName("skips when user config is null")
        void dispatch_nullUserConfig_skips() {
            when(configPersistenceService.buildProperties(1L)).thenReturn(null);

            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1), globalDefaults, configPersistenceService);
            dispatcher.dispatch(testEvent);

            verify(channel1, never()).send(any(), any());
        }

        @Test
        @DisplayName("skips when user config has enabled=false")
        void dispatch_disabledConfig_skips() {
            NotificationProperties disabledProps = createEnabledProps();
            disabledProps.setEnabled(false);
            when(configPersistenceService.buildProperties(1L)).thenReturn(disabledProps);

            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1), globalDefaults, configPersistenceService);
            dispatcher.dispatch(testEvent);

            verify(channel1, never()).send(any(), any());
        }

        @Test
        @DisplayName("skips disabled channels")
        void dispatch_disabledChannel_skipsChannel() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);

            when(channel1.getChannelId()).thenReturn("ch1");
            when(channel1.isEnabled(userProps)).thenReturn(false);
            when(channel2.getChannelId()).thenReturn("ch2");
            when(channel2.isEnabled(userProps)).thenReturn(true);
            when(channel2.send(testEvent, userProps)).thenReturn(NotificationResult.ok("ch2"));

            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2), globalDefaults, configPersistenceService);
            dispatcher.dispatch(testEvent);

            verify(channel1, never()).send(any(), any());
            verify(channel2).send(testEvent, userProps);
        }

        @Test
        @DisplayName("skips all channels when none are enabled")
        void dispatch_allChannelsDisabled_sendsNothing() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);

            when(channel1.isEnabled(userProps)).thenReturn(false);
            when(channel2.isEnabled(userProps)).thenReturn(false);

            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2), globalDefaults, configPersistenceService);
            dispatcher.dispatch(testEvent);

            verify(channel1, never()).send(any(), any());
            verify(channel2, never()).send(any(), any());
        }
    }

    @Nested
    @DisplayName("Send scenarios")
    class SendTests {

        @Test
        @DisplayName("sends to enabled channels")
        void dispatch_enabledChannel_sends() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);

            when(channel1.getChannelId()).thenReturn("ch1");
            when(channel1.isEnabled(userProps)).thenReturn(true);
            when(channel1.send(testEvent, userProps)).thenReturn(NotificationResult.ok("ch1"));

            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1), globalDefaults, configPersistenceService);
            dispatcher.dispatch(testEvent);

            verify(channel1).send(testEvent, userProps);
        }

        @Test
        @DisplayName("dispatchDetailed returns per-channel delivery result")
        void dispatchDetailed_enabledChannel_returnsDeliveryResult() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);

            when(channel1.getChannelId()).thenReturn("ch1");
            when(channel1.isEnabled(userProps)).thenReturn(true);
            when(channel1.send(testEvent, userProps)).thenReturn(NotificationResult.ok("ch1"));

            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1), globalDefaults, configPersistenceService);
            NotificationDispatchReport report = dispatcher.dispatchDetailed(testEvent);

            assertThat(report.success()).isTrue();
            assertThat(report.deliveries()).singleElement().satisfies(delivery -> {
                assertThat(delivery.channelId()).isEqualTo("ch1");
                assertThat(delivery.status()).isEqualTo("SENT");
                assertThat(delivery.attempts()).isEqualTo(1);
                assertThat(delivery.errorMessage()).isNull();
            });
        }

        @Test
        @DisplayName("sends to multiple enabled channels")
        void dispatch_multipleEnabledChannels_sendsToAll() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);

            when(channel1.getChannelId()).thenReturn("ch1");
            when(channel1.isEnabled(userProps)).thenReturn(true);
            when(channel1.send(testEvent, userProps)).thenReturn(NotificationResult.ok("ch1"));

            when(channel2.getChannelId()).thenReturn("ch2");
            when(channel2.isEnabled(userProps)).thenReturn(true);
            when(channel2.send(testEvent, userProps)).thenReturn(NotificationResult.ok("ch2"));

            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2), globalDefaults, configPersistenceService);
            dispatcher.dispatch(testEvent);

            verify(channel1).send(testEvent, userProps);
            verify(channel2).send(testEvent, userProps);
        }

        @Test
        @DisplayName("targeted dispatch only retries requested channels")
        void dispatchDetailed_targetedChannels_skipsPreviouslySentChannel() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);

            when(channel1.getChannelId()).thenReturn("feishu");
            when(channel2.getChannelId()).thenReturn("wecom");
            when(channel2.isEnabled(userProps)).thenReturn(true);
            when(channel2.send(testEvent, userProps)).thenReturn(NotificationResult.ok("wecom"));

            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2), globalDefaults, configPersistenceService);
            NotificationDispatchReport report = dispatcher.dispatchDetailed(testEvent, Set.of("wecom"));

            assertThat(report.success()).isTrue();
            assertThat(report.deliveries()).singleElement()
                    .extracting(NotificationDeliveryResult::channelId)
                    .isEqualTo("wecom");
            verify(channel1, never()).isEnabled(any());
            verify(channel1, never()).send(any(), any());
            verify(channel2).send(testEvent, userProps);
        }
    }

    @Nested
    @DisplayName("Retry scenarios")
    class RetryTests {

        @Test
        @DisplayName("retries on failure and succeeds on third attempt")
        void dispatch_failsTwice_succeedsOnThirdAttempt() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);

            when(channel1.getChannelId()).thenReturn("ch1");
            when(channel1.isEnabled(userProps)).thenReturn(true);
            when(channel1.send(testEvent, userProps))
                    .thenReturn(NotificationResult.fail("ch1", "timeout"))
                    .thenReturn(NotificationResult.fail("ch1", "timeout"))
                    .thenReturn(NotificationResult.ok("ch1"));

            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1), globalDefaults, configPersistenceService);
            dispatcher.dispatch(testEvent);

            verify(channel1, times(3)).send(testEvent, userProps);
        }

        @Test
        @DisplayName("stops retrying after max attempts exhausted")
        void dispatch_allAttemptsFail_returnsLastFailure() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);

            when(channel1.getChannelId()).thenReturn("ch1");
            when(channel1.isEnabled(userProps)).thenReturn(true);
            when(channel1.send(testEvent, userProps))
                    .thenReturn(NotificationResult.fail("ch1", "error"));

            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1), globalDefaults, configPersistenceService);
            dispatcher.dispatch(testEvent);

            // maxAttempts=3, so send is called exactly 3 times
            verify(channel1, times(3)).send(testEvent, userProps);
        }

        @Test
        @DisplayName("dispatchDetailed records failed delivery after retries")
        void dispatchDetailed_allAttemptsFail_returnsFailureDelivery() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);

            when(channel1.getChannelId()).thenReturn("ch1");
            when(channel1.isEnabled(userProps)).thenReturn(true);
            when(channel1.send(testEvent, userProps))
                    .thenReturn(NotificationResult.fail("ch1", "error"));

            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1), globalDefaults, configPersistenceService);
            NotificationDispatchReport report = dispatcher.dispatchDetailed(testEvent);

            assertThat(report.success()).isFalse();
            assertThat(report.deliveries()).singleElement().satisfies(delivery -> {
                assertThat(delivery.channelId()).isEqualTo("ch1");
                assertThat(delivery.status()).isEqualTo("FAILED");
                assertThat(delivery.attempts()).isEqualTo(3);
                assertThat(delivery.errorMessage()).isEqualTo("error");
            });
        }
    }

    @Nested
    @DisplayName("Durable delivery scenarios")
    class DurableDeliveryTests {

        @Test
        @DisplayName("reports each success before the next channel is sent")
        void dispatchDetailed_successCallback_invokedBeforeNextChannel() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
            List<String> timeline = new ArrayList<>();
            when(channel1.getChannelId()).thenReturn("feishu");
            when(channel1.isEnabled(userProps)).thenReturn(true);
            when(channel1.send(testEvent, userProps)).thenReturn(NotificationResult.ok("feishu"));
            when(channel2.getChannelId()).thenReturn("wecom");
            when(channel2.isEnabled(userProps)).thenReturn(true);
            when(channel2.send(testEvent, userProps)).thenAnswer(invocation -> {
                timeline.add("send:wecom");
                return NotificationResult.ok("wecom");
            });
            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2), globalDefaults, configPersistenceService);

            NotificationDispatchReport report = dispatcher.dispatchDetailed(testEvent, null, Set.of(), delivery -> {
                assertThat(delivery.status()).isEqualTo("SENT");
                timeline.add("recorded:" + delivery.channelId());
            });

            assertThat(timeline).containsExactly("recorded:feishu", "send:wecom", "recorded:wecom");
            assertThat(report.deliveries())
                    .extracting(NotificationDeliveryResult::channelId)
                    .containsExactly("feishu", "wecom");
        }

        @Test
        @DisplayName("never calls a targeted channel that already succeeded")
        void dispatchDetailed_targetedAlreadySent_skipsWithoutCalling() {
            NotificationDispatchReport report = dispatchWithFeishuAlreadySent(Set.of("feishu", "wecom"), new ArrayList<>());

            assertOnlyWecomDelivered(report);
            verify(channel1, never()).isEnabled(any());
            verify(channel1, never()).send(any(), any());
        }

        @Test
        @DisplayName("falls back to all channels except the ones that already succeeded")
        void dispatchDetailed_fullFallbackAlreadySent_skipsWithoutCalling() {
            NotificationDispatchReport report = dispatchWithFeishuAlreadySent(null, new ArrayList<>());

            assertOnlyWecomDelivered(report);
            verify(channel1, never()).isEnabled(any());
            verify(channel1, never()).send(any(), any());
        }

        @Test
        @DisplayName("reports only the newly sent channel to the success callback")
        void dispatchDetailed_alreadySent_callbackReportsOnlyNewSuccess() {
            List<NotificationDeliveryResult> recorded = new ArrayList<>();

            dispatchWithFeishuAlreadySent(null, recorded);

            assertThat(recorded)
                    .extracting(NotificationDeliveryResult::channelId)
                    .containsExactly("wecom");
        }

        @Test
        @DisplayName("returns an empty report when every target already succeeded")
        void dispatchDetailed_allTargetsAlreadySent_returnsEmptyReport() {
            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2), globalDefaults, configPersistenceService);
            List<NotificationDeliveryResult> recorded = new ArrayList<>();

            NotificationDispatchReport report = dispatcher.dispatchDetailed(
                    testEvent, Set.of("ch1"), Set.of("ch1"), recorded::add);

            assertThat(report.deliveries()).isEmpty();
            assertThat(recorded).isEmpty();
            verifyNoInteractions(channel1, channel2, configPersistenceService);
        }

        @Test
        @DisplayName("returns an empty report without loading user config when every existing channel already succeeded")
        void dispatchDetailed_fullFallbackAllChannelsAlreadySent_skipsUserConfig() {
            when(channel1.getChannelId()).thenReturn("feishu");
            when(channel2.getChannelId()).thenReturn("wecom");
            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2), globalDefaults, configPersistenceService);
            List<NotificationDeliveryResult> recorded = new ArrayList<>();

            NotificationDispatchReport report = dispatcher.dispatchDetailed(
                    testEvent, null, Set.of("feishu", "wecom"), recorded::add);

            assertThat(report.deliveries()).isEmpty();
            assertThat(recorded).isEmpty();
            verify(configPersistenceService, never()).buildProperties(any());
            verify(channel1, never()).isEnabled(any());
            verify(channel2, never()).isEnabled(any());
            verify(channel1, never()).send(any(), any());
            verify(channel2, never()).send(any(), any());
        }

        @Test
        @DisplayName("isolates an enabled-check exception to that channel and continues")
        void dispatchDetailed_enabledCheckThrows_recordsFailureAndContinues() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
            when(channel1.getChannelId()).thenReturn("feishu");
            when(channel1.isEnabled(userProps)).thenThrow(new IllegalStateException("config corrupted"));
            when(channel2.getChannelId()).thenReturn("wecom");
            when(channel2.isEnabled(userProps)).thenReturn(true);
            when(channel2.send(testEvent, userProps)).thenReturn(NotificationResult.ok("wecom"));
            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2), globalDefaults, configPersistenceService);

            NotificationDispatchReport report = dispatcher.dispatchDetailed(testEvent);

            assertThat(report.deliveries()).containsExactly(
                    NotificationDeliveryResult.failed("feishu", 0, "channel_enabled_check_failed"),
                    NotificationDeliveryResult.sent("wecom", 1));
            verify(channel1, never()).send(any(), any());
            verify(channel2).send(testEvent, userProps);
        }

        @Test
        @DisplayName("stops before the next channel when recording a success fails")
        void dispatchDetailed_successCallbackThrows_stopsRemainingChannels() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
            when(channel1.getChannelId()).thenReturn("feishu");
            when(channel1.isEnabled(userProps)).thenReturn(true);
            when(channel1.send(testEvent, userProps)).thenReturn(NotificationResult.ok("feishu"));
            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2), globalDefaults, configPersistenceService);

            assertThatThrownBy(() -> dispatcher.dispatchDetailed(testEvent, null, Set.of(),
                    delivery -> { throw new OptimisticLockingFailureException("告警投递已被其他执行者接管"); }))
                    .isInstanceOf(OptimisticLockingFailureException.class);

            // 回调异常不被吞掉重试，也不被转译：feishu 只发送一次，wecom 不再发送。
            verify(channel1, times(1)).send(testEvent, userProps);
            verify(channel2, never()).isEnabled(any());
            verify(channel2, never()).send(any(), any());
        }

        private NotificationDispatchReport dispatchWithFeishuAlreadySent(
                Set<String> targetChannelIds, List<NotificationDeliveryResult> recorded) {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
            when(channel1.getChannelId()).thenReturn("feishu");
            when(channel2.getChannelId()).thenReturn("wecom");
            when(channel2.isEnabled(userProps)).thenReturn(true);
            when(channel2.send(testEvent, userProps)).thenReturn(NotificationResult.ok("wecom"));
            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2), globalDefaults, configPersistenceService);
            return dispatcher.dispatchDetailed(testEvent, targetChannelIds, Set.of("feishu"), recorded::add);
        }

        private void assertOnlyWecomDelivered(NotificationDispatchReport report) {
            assertThat(report.deliveries())
                    .extracting(NotificationDeliveryResult::channelId)
                    .containsExactly("wecom");
            assertThat(report.success()).isTrue();
        }
    }

    @Nested
    @DisplayName("Interruption scenarios")
    class InterruptionTests {

        @Test
        @DisplayName("records remaining enabled channels on broadcast interruption without retrying or breaking")
        void dispatchDetailed_broadcastInterruptedDuringBackoff_recordsRemainingAndPreservesFlag() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
            NotificationChannel dingtalk = mock(NotificationChannel.class);
            NotificationChannel sms = mock(NotificationChannel.class);
            when(channel1.getChannelId()).thenReturn("feishu");
            when(channel1.isEnabled(userProps)).thenReturn(true);
            when(channel1.send(testEvent, userProps)).thenReturn(NotificationResult.ok("feishu"));
            when(channel2.getChannelId()).thenReturn("wecom");
            when(channel2.isEnabled(userProps)).thenReturn(true);
            when(channel2.send(testEvent, userProps)).thenAnswer(invocation -> {
                Thread.currentThread().interrupt();
                return NotificationResult.fail("wecom", "timeout");
            });
            when(dingtalk.getChannelId()).thenReturn("dingtalk");
            when(dingtalk.isEnabled(userProps)).thenReturn(false);
            when(sms.getChannelId()).thenReturn("sms");
            when(sms.isEnabled(userProps)).thenReturn(true);
            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2, dingtalk, sms), globalDefaults, configPersistenceService);
            List<NotificationDeliveryResult> recorded = new ArrayList<>();

            try {
                NotificationDispatchReport report = dispatcher.dispatchDetailed(
                        testEvent, null, Set.of(), recorded::add);

                assertThat(Thread.currentThread().isInterrupted()).isTrue();
                assertThat(report.deliveries()).containsExactly(
                        NotificationDeliveryResult.sent("feishu", 1),
                        NotificationDeliveryResult.failed("wecom", 1, "interrupted"),
                        NotificationDeliveryResult.skipped("dingtalk", "channel_disabled"),
                        NotificationDeliveryResult.failed("sms", 0, "interrupted_before_send"));
                assertThat(recorded)
                        .extracting(NotificationDeliveryResult::channelId)
                        .containsExactly("feishu");
                verify(channel2, times(1)).send(testEvent, userProps);
                verify(dingtalk, never()).send(any(), any());
                verify(sms, never()).send(any(), any());
            } finally {
                Thread.interrupted();
            }
        }

        @Test
        @DisplayName("handles history, non-targets, and unregistered targets on targeted interruption")
        void dispatchDetailed_targetedInterruptedDuringBackoff_handlesHistoryUnregisteredAndNonTargets() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
            NotificationChannel dingtalk = mock(NotificationChannel.class);
            NotificationChannel sms = mock(NotificationChannel.class);
            when(channel1.getChannelId()).thenReturn("feishu");
            when(channel2.getChannelId()).thenReturn("wecom");
            when(channel2.isEnabled(userProps)).thenReturn(true);
            when(channel2.send(testEvent, userProps)).thenAnswer(invocation -> {
                Thread.currentThread().interrupt();
                return NotificationResult.fail("wecom", "timeout");
            });
            when(dingtalk.getChannelId()).thenReturn("dingtalk");
            when(sms.getChannelId()).thenReturn("sms");
            when(sms.isEnabled(userProps)).thenReturn(true);
            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2, dingtalk, sms), globalDefaults, configPersistenceService);
            List<NotificationDeliveryResult> recorded = new ArrayList<>();

            try {
                NotificationDispatchReport report = dispatcher.dispatchDetailed(
                        testEvent,
                        Set.of("feishu", "wecom", "sms", "missing"),
                        Set.of("feishu"),
                        recorded::add);

                assertThat(Thread.currentThread().isInterrupted()).isTrue();
                assertThat(report.deliveries()).containsExactly(
                        NotificationDeliveryResult.failed("wecom", 1, "interrupted"),
                        NotificationDeliveryResult.failed("sms", 0, "interrupted_before_send"),
                        NotificationDeliveryResult.skipped("missing", "channel_unavailable"));
                assertThat(recorded).isEmpty();
                verify(channel1, never()).isEnabled(any());
                verify(channel1, never()).send(any(), any());
                verify(channel2, times(1)).send(testEvent, userProps);
                verify(dingtalk, never()).isEnabled(any());
                verify(dingtalk, never()).send(any(), any());
                verify(sms, never()).send(any(), any());
            } finally {
                Thread.interrupted();
            }
        }

        @Test
        @DisplayName("skips previously succeeded channels on full-fallback interruption")
        void dispatchDetailed_fullFallbackInterruptedDuringBackoff_skipsAlreadySucceededChannels() {
            NotificationProperties userProps = createEnabledProps();
            when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);
            NotificationChannel sms = mock(NotificationChannel.class);
            when(channel1.getChannelId()).thenReturn("feishu");
            when(channel2.getChannelId()).thenReturn("wecom");
            when(channel2.isEnabled(userProps)).thenReturn(true);
            when(channel2.send(testEvent, userProps)).thenAnswer(invocation -> {
                Thread.currentThread().interrupt();
                return NotificationResult.fail("wecom", "timeout");
            });
            when(sms.getChannelId()).thenReturn("sms");
            when(sms.isEnabled(userProps)).thenReturn(true);
            NotificationDispatcher dispatcher = new NotificationDispatcher(
                    List.of(channel1, channel2, sms), globalDefaults, configPersistenceService);
            List<NotificationDeliveryResult> recorded = new ArrayList<>();

            try {
                NotificationDispatchReport report = dispatcher.dispatchDetailed(
                        testEvent, null, Set.of("feishu"), recorded::add);

                assertThat(Thread.currentThread().isInterrupted()).isTrue();
                assertThat(report.deliveries()).containsExactly(
                        NotificationDeliveryResult.failed("wecom", 1, "interrupted"),
                        NotificationDeliveryResult.failed("sms", 0, "interrupted_before_send"));
                assertThat(recorded).isEmpty();
                verify(channel1, never()).isEnabled(any());
                verify(channel1, never()).send(any(), any());
                verify(channel2, times(1)).send(testEvent, userProps);
                verify(sms, never()).send(any(), any());
            } finally {
                Thread.interrupted();
            }
        }
    }

    @Test
    @DisplayName("dispatch with empty channel list does nothing")
    void dispatch_emptyChannelList_noExceptions() {
        NotificationProperties userProps = createEnabledProps();
        when(configPersistenceService.buildProperties(1L)).thenReturn(userProps);

        NotificationDispatcher dispatcher = new NotificationDispatcher(
                Collections.emptyList(), globalDefaults, configPersistenceService);
        dispatcher.dispatch(testEvent);
        // No exceptions thrown
    }
}
