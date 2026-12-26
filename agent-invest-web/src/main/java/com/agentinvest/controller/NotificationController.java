package com.agentinvest.controller;

import com.agentinvest.common.result.Result;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.form.notification.NotificationConfigForm;
import com.agentinvest.form.notification.TestChannelForm;
import com.agentinvest.notification.channel.NotificationResult;
import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.NotificationTestService;
import com.agentinvest.notification.persistence.NotificationConfigEntity;
import com.agentinvest.notification.persistence.NotificationConfigPersistenceService;
import com.agentinvest.vo.notification.NotificationConfigVO;
import com.agentinvest.vo.notification.TestResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/notification-config")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationProperties properties;
    private final NotificationConfigPersistenceService configPersistenceService;
    private final NotificationTestService notificationTestService;

    @GetMapping
    public Result<NotificationConfigVO> getConfig() {
        Long userId = StpUtils.getUserId();
        NotificationConfigEntity entity = configPersistenceService.getByUserId(userId);

        NotificationConfigVO vo = new NotificationConfigVO();
        if (entity != null) {
            vo.setEnabled(Boolean.TRUE.equals(entity.getEnabled()));
            vo.setDetailUrlTemplate(entity.getDetailUrlTemplate() != null ? entity.getDetailUrlTemplate() : "");
            vo.setFeishu(new NotificationConfigVO.FeishuVO(
                    Boolean.TRUE.equals(entity.getFeishuEnabled()),
                    entity.getFeishuWebhookUrl() != null && !entity.getFeishuWebhookUrl().isBlank(),
                    entity.getFeishuSecret() != null && !entity.getFeishuSecret().isBlank()
            ));
            vo.setWecom(new NotificationConfigVO.WeComVO(
                    Boolean.TRUE.equals(entity.getWecomEnabled()),
                    entity.getWecomWebhookUrl() != null && !entity.getWecomWebhookUrl().isBlank()
            ));
        } else {
            vo.setEnabled(false);
            vo.setDetailUrlTemplate("");
            vo.setFeishu(new NotificationConfigVO.FeishuVO(false, false, false));
            vo.setWecom(new NotificationConfigVO.WeComVO(false, false));
        }
        vo.setRetry(new NotificationConfigVO.RetryVO(
                properties.getRetry().getMaxAttempts(),
                properties.getRetry().getBackoffDelay(),
                properties.getRetry().getBackoffMultiplier()
        ));
        return Result.success(vo);
    }

    @PutMapping
    public Result<NotificationConfigVO> saveConfig(@RequestBody NotificationConfigForm form) {
        Long userId = StpUtils.getUserId();

        NotificationConfigEntity entity = new NotificationConfigEntity();
        entity.setEnabled(form.getEnabled() != null ? form.getEnabled() : false);
        entity.setDetailUrlTemplate(form.getDetailUrlTemplate());
        if (form.getFeishu() != null) {
            entity.setFeishuEnabled(form.getFeishu().getEnabled());
            if (form.getFeishu().getWebhookUrl() != null && !form.getFeishu().getWebhookUrl().isBlank()) {
                entity.setFeishuWebhookUrl(form.getFeishu().getWebhookUrl());
            }
            if (form.getFeishu().getSecret() != null && !form.getFeishu().getSecret().isBlank()) {
                entity.setFeishuSecret(form.getFeishu().getSecret());
            }
        }
        if (form.getWecom() != null) {
            entity.setWecomEnabled(form.getWecom().getEnabled());
            if (form.getWecom().getWebhookUrl() != null && !form.getWecom().getWebhookUrl().isBlank()) {
                entity.setWecomWebhookUrl(form.getWecom().getWebhookUrl());
            }
        }

        configPersistenceService.upsertByUserId(userId, entity);
        return getConfig();
    }

    @PutMapping("/test")
    public Result<TestResultVO> testChannel(@RequestBody TestChannelForm form) {
        Long userId = StpUtils.getUserId();
        NotificationResult result = notificationTestService.testChannel(
                userId,
                form != null ? form.getChannelId() : null,
                form != null ? toProperties(form.getConfig()) : null
        );
        return Result.success(new TestResultVO(result.success(), result.errorMessage()));
    }

    private NotificationProperties toProperties(NotificationConfigForm form) {
        if (form == null) {
            return null;
        }
        NotificationProperties props = new NotificationProperties();
        props.setEnabled(Boolean.TRUE.equals(form.getEnabled()));
        props.setDetailUrlTemplate(form.getDetailUrlTemplate() != null ? form.getDetailUrlTemplate() : "");

        if (form.getFeishu() != null) {
            NotificationProperties.FeishuProperties feishu = new NotificationProperties.FeishuProperties();
            feishu.setEnabled(Boolean.TRUE.equals(form.getFeishu().getEnabled()));
            feishu.setWebhookUrl(form.getFeishu().getWebhookUrl() != null
                    ? form.getFeishu().getWebhookUrl()
                    : "");
            feishu.setSecret(form.getFeishu().getSecret() != null ? form.getFeishu().getSecret() : "");
            props.setFeishu(feishu);
        }
        if (form.getWecom() != null) {
            NotificationProperties.WeComProperties wecom = new NotificationProperties.WeComProperties();
            wecom.setEnabled(Boolean.TRUE.equals(form.getWecom().getEnabled()));
            wecom.setWebhookUrl(form.getWecom().getWebhookUrl() != null ? form.getWecom().getWebhookUrl() : "");
            props.setWecom(wecom);
        }

        return props;
    }

}
