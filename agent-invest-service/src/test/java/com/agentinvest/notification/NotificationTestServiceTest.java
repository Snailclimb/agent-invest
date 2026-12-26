package com.agentinvest.notification;

import com.agentinvest.notification.channel.NotificationChannel;
import com.agentinvest.notification.channel.NotificationResult;
import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.event.NotificationEvent;
import com.agentinvest.notification.persistence.NotificationConfigPersistenceService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationTestServiceTest {

    @Mock
    private NotificationConfigPersistenceService configPersistenceService;

    private NotificationProperties globalDefaults;

    @BeforeEach
    void setUp() {
        globalDefaults = new NotificationProperties();
        globalDefaults.getFeishu().setWebhookUrl("https://global.example.com/feishu");
        globalDefaults.getFeishu().setSecret("global-secret");
        globalDefaults.getWecom().setWebhookUrl("https://global.example.com/wecom");
    }

    @Test
    void draftModeSendsFeishuWhenSwitchesAreDisabledButWebhookIsPresent() {
        RecordingChannel feishu = new RecordingChannel("feishu");
        NotificationTestService service = newService(feishu);
        NotificationProperties draft = new NotificationProperties();
        draft.setEnabled(false);
        draft.getFeishu().setEnabled(false);
        draft.getFeishu().setWebhookUrl(" https://draft.example.com/feishu ");
        when(configPersistenceService.buildProperties(1L)).thenReturn(null);

        NotificationResult result = service.testChannel(1L, "feishu", draft);

        assertThat(result.success()).isTrue();
        assertThat(feishu.sendCount).isEqualTo(1);
        assertThat(feishu.sentProps.isEnabled()).isTrue();
        assertThat(feishu.sentProps.getFeishu().isEnabled()).isTrue();
        assertThat(feishu.sentProps.getFeishu().getWebhookUrl())
                .isEqualTo("https://draft.example.com/feishu");
    }

    @Test
    void draftModeReusesSavedFeishuSecretWhenDraftSecretIsBlank() {
        RecordingChannel feishu = new RecordingChannel("feishu");
        NotificationTestService service = newService(feishu);
        NotificationProperties saved = new NotificationProperties();
        saved.getFeishu().setEnabled(true);
        saved.getFeishu().setWebhookUrl("https://saved.example.com/feishu");
        saved.getFeishu().setSecret("saved-secret");
        NotificationProperties draft = new NotificationProperties();
        draft.getFeishu().setWebhookUrl("https://draft.example.com/feishu");
        draft.getFeishu().setSecret(" ");
        when(configPersistenceService.buildProperties(1L)).thenReturn(saved);

        NotificationResult result = service.testChannel(1L, "feishu", draft);

        assertThat(result.success()).isTrue();
        assertThat(feishu.sentProps.getFeishu().getWebhookUrl())
                .isEqualTo("https://draft.example.com/feishu");
        assertThat(feishu.sentProps.getFeishu().getSecret()).isEqualTo("saved-secret");
    }

    @Test
    void draftModeReusesSavedWecomWebhookWhenDraftWebhookIsBlank() {
        RecordingChannel wecom = new RecordingChannel("wecom");
        NotificationTestService service = newService(wecom);
        NotificationProperties saved = new NotificationProperties();
        saved.getWecom().setEnabled(true);
        saved.getWecom().setWebhookUrl("https://saved.example.com/wecom");
        NotificationProperties draft = new NotificationProperties();
        when(configPersistenceService.buildProperties(1L)).thenReturn(saved);

        NotificationResult result = service.testChannel(1L, "wecom", draft);

        assertThat(result.success()).isTrue();
        assertThat(wecom.sendCount).isEqualTo(1);
        assertThat(wecom.sentProps.getWecom().isEnabled()).isTrue();
        assertThat(wecom.sentProps.getWecom().getWebhookUrl()).isEqualTo("https://saved.example.com/wecom");
    }

    @Test
    void draftModeDoesNotSendWhenNoWebhookIsAvailable() {
        RecordingChannel feishu = new RecordingChannel("feishu");
        NotificationTestService service = new NotificationTestService(
                new NotificationProperties(),
                configPersistenceService,
                List.of(feishu)
        );
        NotificationProperties draft = new NotificationProperties();
        when(configPersistenceService.buildProperties(1L)).thenReturn(null);

        NotificationResult result = service.testChannel(1L, "feishu", draft);

        assertThat(result.success()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("渠道未启用或 Webhook URL 未配置");
        assertThat(feishu.sendCount).isZero();
    }

    @Test
    void savedModeKeepsOldChannelIdOnlyBehavior() {
        RecordingChannel feishu = new RecordingChannel("feishu");
        NotificationTestService service = newService(feishu);
        NotificationProperties saved = new NotificationProperties();
        saved.setEnabled(false);
        saved.getFeishu().setEnabled(true);
        saved.getFeishu().setWebhookUrl("https://saved.example.com/feishu");
        when(configPersistenceService.buildProperties(1L)).thenReturn(saved);

        NotificationResult result = service.testChannel(1L, "feishu", null);

        assertThat(result.success()).isTrue();
        assertThat(feishu.sendCount).isEqualTo(1);
        assertThat(feishu.sentProps).isSameAs(saved);
    }

    private NotificationTestService newService(RecordingChannel channel) {
        return new NotificationTestService(globalDefaults, configPersistenceService, List.of(channel));
    }

    private static class RecordingChannel implements NotificationChannel {

        private final String channelId;
        private int sendCount;
        private NotificationProperties sentProps;

        private RecordingChannel(String channelId) {
            this.channelId = channelId;
        }

        @Override
        public String getChannelId() {
            return channelId;
        }

        @Override
        public boolean isEnabled() {
            return false;
        }

        @Override
        public boolean isEnabled(NotificationProperties props) {
            if ("feishu".equals(channelId)) {
                return props.getFeishu().isEnabled()
                        && props.getFeishu().getWebhookUrl() != null
                        && !props.getFeishu().getWebhookUrl().isBlank();
            }
            if ("wecom".equals(channelId)) {
                return props.getWecom().isEnabled()
                        && props.getWecom().getWebhookUrl() != null
                        && !props.getWecom().getWebhookUrl().isBlank();
            }
            return false;
        }

        @Override
        public NotificationResult send(NotificationEvent event, NotificationProperties properties) {
            sendCount++;
            sentProps = properties;
            return NotificationResult.ok(channelId);
        }
    }
}
