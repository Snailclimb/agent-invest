package com.agentinvest.notification;

import com.agentinvest.notification.channel.NotificationChannel;
import com.agentinvest.notification.channel.NotificationResult;
import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.event.NotificationEvent;
import com.agentinvest.notification.persistence.NotificationConfigPersistenceService;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class NotificationTestService {

    private static final String FEISHU = "feishu";
    private static final String WECOM = "wecom";

    private final NotificationProperties globalDefaults;
    private final NotificationConfigPersistenceService configPersistenceService;
    private final List<NotificationChannel> channels;

    public NotificationResult testChannel(Long userId, String channelId, NotificationProperties draftProps) {
        String safeChannelId = trimToEmpty(channelId);
        if (safeChannelId.isBlank()) {
            return NotificationResult.fail("notification", "channelId 不能为空");
        }

        return channels.stream()
                .filter(channel -> safeChannelId.equals(channel.getChannelId()))
                .findFirst()
                .map(channel -> sendTest(channel, userId, safeChannelId, draftProps))
                .orElse(NotificationResult.fail(safeChannelId, "未找到渠道: " + safeChannelId));
    }

    private NotificationResult sendTest(NotificationChannel channel, Long userId, String channelId,
                                        NotificationProperties draftProps) {
        NotificationProperties effectiveProps = draftProps == null
                ? resolveSavedOrDefaultProperties(userId)
                : mergeDraftProperties(channelId, draftProps, configPersistenceService.buildProperties(userId));
        if (!channel.isEnabled(effectiveProps)) {
            return NotificationResult.fail(channelId, "渠道未启用或 Webhook URL 未配置");
        }

        NotificationEvent testEvent = new NotificationEvent(
                userId, "test-session", "000000", "测试股票", "COMPLETED",
                "这是一条测试通知", "测试查询", LocalDateTime.now()
        );
        return channel.send(testEvent, effectiveProps);
    }

    private NotificationProperties resolveSavedOrDefaultProperties(Long userId) {
        NotificationProperties userProps = configPersistenceService.buildProperties(userId);
        return userProps != null ? userProps : globalDefaults;
    }

    private NotificationProperties mergeDraftProperties(String channelId, NotificationProperties draftProps,
                                                        NotificationProperties savedProps) {
        NotificationProperties.FeishuProperties draftFeishu = feishuProps(draftProps);
        NotificationProperties.FeishuProperties savedFeishu = feishuProps(savedProps);
        NotificationProperties.FeishuProperties defaultFeishu = feishuProps(globalDefaults);
        NotificationProperties.WeComProperties draftWecom = wecomProps(draftProps);
        NotificationProperties.WeComProperties savedWecom = wecomProps(savedProps);
        NotificationProperties.WeComProperties defaultWecom = wecomProps(globalDefaults);

        NotificationProperties merged = new NotificationProperties();
        merged.setEnabled(true);
        merged.setDetailUrlTemplate(firstNonNull(
                draftProps.getDetailUrlTemplate(),
                savedProps != null ? savedProps.getDetailUrlTemplate() : null,
                globalDefaults.getDetailUrlTemplate()
        ));
        merged.setRetry(globalDefaults.getRetry());

        NotificationProperties.FeishuProperties feishu = new NotificationProperties.FeishuProperties();
        feishu.setEnabled(FEISHU.equals(channelId) || enabled(draftFeishu, savedFeishu, defaultFeishu));
        feishu.setWebhookUrl(firstNonBlank(
                draftFeishu.getWebhookUrl(),
                savedFeishu.getWebhookUrl(),
                defaultFeishu.getWebhookUrl()
        ));
        feishu.setSecret(firstNonBlank(
                draftFeishu.getSecret(),
                savedFeishu.getSecret(),
                defaultFeishu.getSecret()
        ));
        merged.setFeishu(feishu);

        NotificationProperties.WeComProperties wecom = new NotificationProperties.WeComProperties();
        wecom.setEnabled(WECOM.equals(channelId) || enabled(draftWecom, savedWecom, defaultWecom));
        wecom.setWebhookUrl(firstNonBlank(
                draftWecom.getWebhookUrl(),
                savedWecom.getWebhookUrl(),
                defaultWecom.getWebhookUrl()
        ));
        merged.setWecom(wecom);

        return merged;
    }

    private NotificationProperties.FeishuProperties feishuProps(NotificationProperties props) {
        if (props == null || props.getFeishu() == null) {
            return new NotificationProperties.FeishuProperties();
        }
        return props.getFeishu();
    }

    private NotificationProperties.WeComProperties wecomProps(NotificationProperties props) {
        if (props == null || props.getWecom() == null) {
            return new NotificationProperties.WeComProperties();
        }
        return props.getWecom();
    }

    private boolean enabled(NotificationProperties.FeishuProperties draft,
                            NotificationProperties.FeishuProperties saved,
                            NotificationProperties.FeishuProperties defaults) {
        return draft.isEnabled()
                || (saved != null && saved.isEnabled())
                || (defaults != null && defaults.isEnabled());
    }

    private boolean enabled(NotificationProperties.WeComProperties draft,
                            NotificationProperties.WeComProperties saved,
                            NotificationProperties.WeComProperties defaults) {
        return draft.isEnabled()
                || (saved != null && saved.isEnabled())
                || (defaults != null && defaults.isEnabled());
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            String trimmed = trimToEmpty(value);
            if (!trimmed.isBlank()) {
                return trimmed;
            }
        }
        return "";
    }

    private String firstNonNull(String... values) {
        for (String value : values) {
            if (value != null) {
                return value;
            }
        }
        return "";
    }

    private String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
