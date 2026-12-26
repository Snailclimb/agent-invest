package com.agentinvest.notification.channel.feishu;

import com.agentinvest.notification.channel.NotificationChannel;
import com.agentinvest.notification.channel.NotificationResult;
import com.agentinvest.notification.channel.wecom.WeComChannel;
import com.agentinvest.notification.config.NotificationProperties;
import com.agentinvest.notification.event.NotificationEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

@Slf4j
public class FeishuChannel implements NotificationChannel {

    private static final String CHANNEL_ID = "feishu";
    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final RestClient restClient;
    private final NotificationProperties properties;

    public FeishuChannel(RestClient restClient, NotificationProperties properties) {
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
        NotificationProperties.FeishuProperties feishu = props.getFeishu();
        return feishu.isEnabled()
                && feishu.getWebhookUrl() != null
                && !feishu.getWebhookUrl().isBlank();
    }

    @Override
    public NotificationResult send(NotificationEvent event, NotificationProperties props) {
        String webhookUrl = props.getFeishu().getWebhookUrl();
        try {
            String payload = buildPayload(event, props);
            log.info("feishu_sending sessionId={} payloadLength={}", event.sessionId(), payload.length());

            ResponseEntity<String> response = restClient.post()
                    .uri(webhookUrl)
                    .header("Content-Type", "application/json;charset=UTF-8")
                    .body(payload)
                    .retrieve()
                    .toEntity(String.class);

            String body = response.getBody();
            log.info("feishu_response sessionId={} status={}", event.sessionId(), response.getStatusCode());
            return parseResponse(body);
        } catch (Exception e) {
            log.error("feishu_send_failed sessionId={}", event.sessionId(), e);
            return NotificationResult.fail(CHANNEL_ID, e.getMessage());
        }
    }

    static NotificationResult parseResponse(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return NotificationResult.fail(CHANNEL_ID, "飞书返回空响应");
        }
        try {
            JsonNode root = OBJECT_MAPPER.readTree(responseBody);
            if (root == null || !root.isObject()) {
                return NotificationResult.fail(CHANNEL_ID, "飞书响应不是 JSON 对象");
            }
            JsonNode codeNode = root.has("code") ? root.get("code") : root.get("StatusCode");
            if (codeNode == null || !codeNode.isIntegralNumber() || !codeNode.canConvertToInt()) {
                return NotificationResult.fail(CHANNEL_ID, "飞书响应缺少业务状态码");
            }
            int code = codeNode.asInt();
            if (code == 0) {
                return NotificationResult.ok(CHANNEL_ID);
            }
            String message = root.path("msg").asText(root.path("StatusMessage").asText("unknown error"));
            return NotificationResult.fail(CHANNEL_ID,
                    "飞书返回错误 code=" + code + ", message=" + truncate(message, 200));
        } catch (JsonProcessingException e) {
            return NotificationResult.fail(CHANNEL_ID, "飞书响应解析失败");
        }
    }

    private String buildPayload(NotificationEvent event, NotificationProperties props) throws Exception {
        String cardJson = FeishuMessageBuilder.buildCardMessage(
                event.stockName(),
                event.stockCode(),
                event.sessionStatus(),
                event.summary(),
                WeComChannel.buildDetailUrl(props, event.stockCode())
        );

        // 签名校验：timestamp 和 sign 放在请求体顶层（飞书官方要求）
        String secret = props.getFeishu().getSecret();
        if (secret != null && !secret.isBlank()) {
            long timestamp = System.currentTimeMillis() / 1000;
            String sign = genSign(secret, timestamp);
            // 在 JSON 的第一个 { 后插入 timestamp 和 sign 字段
            return cardJson.replaceFirst("\\{",
                    "{\"timestamp\":\"" + timestamp + "\",\"sign\":\"" + sign + "\",");
        }
        return cardJson;
    }

    /**
     * 飞书签名算法（官方文档 Java 示例）
     * string_to_sign = timestamp + "\n" + secret
     * sign = Base64(HmacSHA256(key=string_to_sign, message=empty))
     */
    static String genSign(String secret, long timestamp) throws Exception {
        String stringToSign = timestamp + "\n" + secret;
        Mac mac = Mac.getInstance(HMAC_SHA256);
        mac.init(new SecretKeySpec(stringToSign.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
        byte[] signData = mac.doFinal(new byte[]{});
        return Base64.getEncoder().encodeToString(signData);
    }

    private static String truncate(String value, int maxLen) {
        if (value == null || value.length() <= maxLen) return value;
        return value.substring(0, maxLen) + "...";
    }
}
