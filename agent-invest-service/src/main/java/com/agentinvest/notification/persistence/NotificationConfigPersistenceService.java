package com.agentinvest.notification.persistence;

import com.agentinvest.common.util.SensitiveDataEncryptor;
import com.agentinvest.notification.config.NotificationProperties;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

@Slf4j
@Service
public class NotificationConfigPersistenceService
        extends ServiceImpl<NotificationConfigMapper, NotificationConfigEntity> {

    private final NotificationProperties globalDefaults;
    private final SensitiveDataEncryptor encryptor;

    public NotificationConfigPersistenceService(NotificationProperties globalDefaults,
                                                SensitiveDataEncryptor encryptor) {
        this.globalDefaults = globalDefaults;
        this.encryptor = encryptor;
    }

    /**
     * 按用户ID查询通知配置
     */
    public NotificationConfigEntity getByUserId(Long userId) {
        if (userId == null) {
            return null;
        }
        return getOne(new LambdaQueryWrapper<NotificationConfigEntity>()
                .eq(NotificationConfigEntity::getUserId, userId)
                .last("LIMIT 1"));
    }

    /**
     * 从数据库加载用户配置，构建 NotificationProperties 快照。
     * 无记录时返回 null（表示用户未配置通知）。
     */
    public NotificationProperties buildProperties(Long userId) {
        NotificationConfigEntity entity = getByUserId(userId);
        if (entity == null) {
            return null;
        }

        NotificationProperties props = new NotificationProperties();
        props.setEnabled(Boolean.TRUE.equals(entity.getEnabled()));
        props.setDetailUrlTemplate(entity.getDetailUrlTemplate() != null ? entity.getDetailUrlTemplate() : "");
        // 全局默认重试配置
        props.setRetry(globalDefaults.getRetry());

        NotificationProperties.FeishuProperties feishu = new NotificationProperties.FeishuProperties();
        feishu.setEnabled(Boolean.TRUE.equals(entity.getFeishuEnabled()));
        feishu.setWebhookUrl(decrypt(entity.getFeishuWebhookUrl()));
        feishu.setSecret(decrypt(entity.getFeishuSecret()));
        props.setFeishu(feishu);

        NotificationProperties.WeComProperties wecom = new NotificationProperties.WeComProperties();
        wecom.setEnabled(Boolean.TRUE.equals(entity.getWecomEnabled()));
        wecom.setWebhookUrl(decrypt(entity.getWecomWebhookUrl()));
        props.setWecom(wecom);

        return props;
    }

    /**
     * 新增或更新用户通知配置（仅更新非 null 字段，避免部分更新覆盖其他渠道）
     */
    public NotificationConfigEntity upsertByUserId(Long userId, NotificationConfigEntity data) {
        encryptSensitiveFields(data);
        NotificationConfigEntity existing = getByUserId(userId);
        if (existing != null) {
            if (data.getEnabled() != null) existing.setEnabled(data.getEnabled());
            if (data.getDetailUrlTemplate() != null) existing.setDetailUrlTemplate(data.getDetailUrlTemplate());
            if (data.getFeishuEnabled() != null) existing.setFeishuEnabled(data.getFeishuEnabled());
            if (data.getFeishuWebhookUrl() != null) existing.setFeishuWebhookUrl(data.getFeishuWebhookUrl());
            if (data.getFeishuSecret() != null) existing.setFeishuSecret(data.getFeishuSecret());
            if (data.getWecomEnabled() != null) existing.setWecomEnabled(data.getWecomEnabled());
            if (data.getWecomWebhookUrl() != null) existing.setWecomWebhookUrl(data.getWecomWebhookUrl());
            updateById(existing);
            return existing;
        }

        data.setUserId(userId);
        save(data);
        return data;
    }

    void encryptSensitiveFields(NotificationConfigEntity entity) {
        entity.setFeishuWebhookUrl(encryptor.encrypt(entity.getFeishuWebhookUrl()));
        entity.setFeishuSecret(encryptor.encrypt(entity.getFeishuSecret()));
        entity.setWecomWebhookUrl(encryptor.encrypt(entity.getWecomWebhookUrl()));
    }

    private String decrypt(String value) {
        String decrypted = encryptor.decrypt(value);
        return decrypted != null ? decrypted : "";
    }

    /** Encrypt credentials written by versions that stored notification settings as plaintext. */
    @EventListener(ApplicationReadyEvent.class)
    public void migrateLegacyPlaintextCredentials() {
        int migrated = 0;
        for (NotificationConfigEntity entity : list()) {
            boolean needsMigration = isPlaintext(entity.getFeishuWebhookUrl())
                    || isPlaintext(entity.getFeishuSecret())
                    || isPlaintext(entity.getWecomWebhookUrl());
            if (needsMigration) {
                encryptSensitiveFields(entity);
                updateById(entity);
                migrated++;
            }
        }
        if (migrated > 0) {
            log.info("notification_credentials_migrated count={}", migrated);
        }
    }

    private boolean isPlaintext(String value) {
        return value != null && !value.isBlank() && !encryptor.isEncrypted(value);
    }
}
