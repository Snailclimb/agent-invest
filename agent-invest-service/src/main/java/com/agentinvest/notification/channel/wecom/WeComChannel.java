package com.agentinvest.notification.channel.wecom;

import com.agentinvest.notification.channel.NotificationChannel;
import com.agentinvest.notification.channel.NotificationResult;
import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.event.NotificationEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.client.RestClient;

@Slf4j
public class WeComChannel implements NotificationChannel {

    private static final String CHANNEL_ID = "wecom";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final RestClient restClient;
    private final NotificationProperties properties;

    public WeComChannel(RestClient restClient, NotificationProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    @Override
    public String getChannelId() {
        return CHANNEL_ID;
    }

    @Override
    public boolean isEnabled() {
        return isEnabled(properties);
    }

    @Override
    public boolean isEnabled(NotificationProperties props) {
        NotificationProperties.WeComProperties wecom = props.getWecom();
        return wecom.isEnabled()
                && wecom.getWebhookUrl() != null
                && !wecom.getWebhookUrl().isBlank();
    }

    @Override
    public NotificationResult send(NotificationEvent event, NotificationProperties props) {
        String webhookUrl = props.getWecom().getWebhookUrl();
        try {
            String payload = WeComMessageBuilder.buildMarkdownMessage(
                    event.stockName(),
                    event.stockCode(),
                    event.sessionStatus(),
                    event.summary(),
                    buildDetailUrl(props, event.stockCode())
            );
            String responseBody = restClient.post()
                    .uri(webhookUrl)
                    .header("Content-Type", "application/json;charset=UTF-8")
                    .body(payload)
                    .retrieve()
                    .toEntity(String.class)
                    .getBody();
            return parseResponse(responseBody);
        } catch (Exception e) {
            log.error("wecom_send_failed sessionId={}", event.sessionId(), e);
            return NotificationResult.fail(CHANNEL_ID, e.getMessage());
        }
    }

    static NotificationResult parseResponse(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return NotificationResult.fail(CHANNEL_ID, "企业微信返回空响应");
        }
        try {
            JsonNode root = OBJECT_MAPPER.readTree(responseBody);
            if (root == null || !root.isObject()) {
                return NotificationResult.fail(CHANNEL_ID, "企业微信响应不是 JSON 对象");
            }
            JsonNode codeNode = root.get("errcode");
            if (codeNode == null || !codeNode.isIntegralNumber() || !codeNode.canConvertToInt()) {
                return NotificationResult.fail(CHANNEL_ID, "企业微信响应缺少业务状态码");
            }
            int errcode = codeNode.intValue();
            if (errcode == 0) {
                return NotificationResult.ok(CHANNEL_ID);
            }
            String errmsg = root.path("errmsg").asText("unknown error");
            return NotificationResult.fail(CHANNEL_ID,
                    "企业微信返回错误 errcode=" + errcode + ", errmsg=" + errmsg);
        } catch (JsonProcessingException e) {
            return NotificationResult.fail(CHANNEL_ID, "企业微信响应解析失败");
        }
    }

    public static String buildDetailUrl(NotificationProperties properties, String stockCode) {
        String template = properties.getDetailUrlTemplate();
        if (template == null || template.isBlank()) {
            return "";
        }
        return template.replace("{stockCode}", stockCode);
    }
}
