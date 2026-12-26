package com.agentinvest.notification.persistence;

import com.agentinvest.common.util.SensitiveDataEncryptor;
import com.agentinvest.notification.config.NotificationProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationConfigPersistenceServiceTest {

    @Test
    void buildProperties_decryptsCredentialsOnlyForInternalUse() {
        SensitiveDataEncryptor encryptor = mock(SensitiveDataEncryptor.class);
        when(encryptor.decrypt("ENC:feishu-url")).thenReturn("feishu-url");
        when(encryptor.decrypt("ENC:secret")).thenReturn("secret");
        when(encryptor.decrypt("ENC:wecom-url")).thenReturn("wecom-url");
        NotificationConfigEntity stored = new NotificationConfigEntity();
        stored.setFeishuWebhookUrl("ENC:feishu-url");
        stored.setFeishuSecret("ENC:secret");
        stored.setWecomWebhookUrl("ENC:wecom-url");
        NotificationConfigPersistenceService service =
                new NotificationConfigPersistenceService(new NotificationProperties(), encryptor) {
                    @Override
                    public NotificationConfigEntity getByUserId(Long userId) {
                        return stored;
                    }
                };

        NotificationProperties properties = service.buildProperties(7L);

        assertEquals("feishu-url", properties.getFeishu().getWebhookUrl());
        assertEquals("secret", properties.getFeishu().getSecret());
        assertEquals("wecom-url", properties.getWecom().getWebhookUrl());
    }

    @Test
    void encryptSensitiveFields_encryptsEveryNotificationCredential() {
        SensitiveDataEncryptor encryptor = mock(SensitiveDataEncryptor.class);
        when(encryptor.encrypt("feishu-url")).thenReturn("ENC:feishu-url");
        when(encryptor.encrypt("secret")).thenReturn("ENC:secret");
        when(encryptor.encrypt("wecom-url")).thenReturn("ENC:wecom-url");
        NotificationConfigPersistenceService service =
                new NotificationConfigPersistenceService(new NotificationProperties(), encryptor);
        NotificationConfigEntity entity = new NotificationConfigEntity();
        entity.setFeishuWebhookUrl("feishu-url");
        entity.setFeishuSecret("secret");
        entity.setWecomWebhookUrl("wecom-url");

        service.encryptSensitiveFields(entity);

        assertEquals("ENC:feishu-url", entity.getFeishuWebhookUrl());
        assertEquals("ENC:secret", entity.getFeishuSecret());
        assertEquals("ENC:wecom-url", entity.getWecomWebhookUrl());
    }
}
