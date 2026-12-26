package com.agentinvest.notification.channel.feishu;

import com.agentinvest.notification.config.NotificationProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class FeishuChannelTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "null", "[]", "{}", "not-json",
            "{\"code\":0.5}", "{\"code\":false}",
            "{\"code\":\"0\"}", "{\"code\":4294967296}"
    })
    void malformedStatusCannotBeReportedAsSuccessfulDelivery(String response) {
        assertFalse(FeishuChannel.parseResponse(response).success());
    }


    private RestClient restClient;
    private NotificationProperties properties;
    private FeishuChannel feishuChannel;

    @BeforeEach
    void setUp() {
        restClient = mock(RestClient.class);
        properties = new NotificationProperties();
        feishuChannel = new FeishuChannel(restClient, properties);
    }

    @Nested
    @DisplayName("genSign()")
    class GenSignTests {

        @Test
        @DisplayName("produces correct Base64 HMAC-SHA256 for known input")
        void genSign_knownInput_correctBase64() throws Exception {
            String expected = "qCaOcLimil1ehZl6GzN2CUL6wgdt4onZPxvw8V+3TzA=";
            String actual = FeishuChannel.genSign("test-secret", 1234567890L);
            assertEquals(expected, actual);
        }

        @Test
        @DisplayName("produces correct result with empty string secret after newline")
        void genSign_emptySecretAfterNewline() throws Exception {
            String result = FeishuChannel.genSign("", 1234567890L);
            assertFalse(result.isBlank());
            assertEquals(result, FeishuChannel.genSign("", 1234567890L));
        }

        @Test
        @DisplayName("different timestamps produce different signatures")
        void genSign_differentTimestamps_differentResults() throws Exception {
            String sign1 = FeishuChannel.genSign("secret", 1000L);
            String sign2 = FeishuChannel.genSign("secret", 2000L);
            assertFalse(sign1.equals(sign2));
        }
    }

    @Nested
    @DisplayName("isEnabled()")
    class IsEnabledTests {

        @Test
        @DisplayName("returns false when webhook URL is blank")
        void isEnabled_blankWebhookUrl_returnsFalse() {
            properties.getFeishu().setEnabled(true);
            properties.getFeishu().setWebhookUrl("");
            assertFalse(feishuChannel.isEnabled());
        }

        @Test
        @DisplayName("returns false when webhook URL is null")
        void isEnabled_nullWebhookUrl_returnsFalse() {
            properties.getFeishu().setEnabled(true);
            properties.getFeishu().setWebhookUrl(null);
            assertFalse(feishuChannel.isEnabled());
        }

        @Test
        @DisplayName("returns false when feishu enabled flag is false")
        void isEnabled_feishuDisabled_returnsFalse() {
            properties.getFeishu().setEnabled(false);
            properties.getFeishu().setWebhookUrl("https://example.com/webhook");
            assertFalse(feishuChannel.isEnabled());
        }

        @Test
        @DisplayName("returns true when webhook URL is set and enabled")
        void isEnabled_webhookSetAndEnabled_returnsTrue() {
            properties.getFeishu().setEnabled(true);
            properties.getFeishu().setWebhookUrl("https://example.com/webhook");
            assertTrue(feishuChannel.isEnabled());
        }

        @Test
        @DisplayName("isEnabled(props) uses provided properties, not instance properties")
        void isEnabled_withProps_usesProvidedProps() {
            properties.getFeishu().setEnabled(false);
            properties.getFeishu().setWebhookUrl("");
            NotificationProperties otherProps = new NotificationProperties();
            otherProps.getFeishu().setEnabled(true);
            otherProps.getFeishu().setWebhookUrl("https://other.example.com/hook");
            assertFalse(feishuChannel.isEnabled());
            assertTrue(feishuChannel.isEnabled(otherProps));
        }
    }

    @Test
    @DisplayName("getChannelId returns 'feishu'")
    void getChannelId_returnsFeishu() {
        assertEquals("feishu", feishuChannel.getChannelId());
    }

    @Test
    void parseResponse_acceptsZeroCodeRegardlessOfJsonWhitespace() {
        assertTrue(FeishuChannel.parseResponse("{\"msg\":\"success\", \"code\": 0}").success());
        assertTrue(FeishuChannel.parseResponse(
                "{\"StatusMessage\":\"success\",\"StatusCode\":0}").success());
    }

    @Test
    void parseResponse_rejectsNonZeroBusinessCode() {
        assertFalse(FeishuChannel.parseResponse("{\"code\":19001,\"msg\":\"invalid sign\"}").success());
    }

    @Test
    void parseResponse_rejectsMalformedOrMissingCode() {
        assertFalse(FeishuChannel.parseResponse("not-json").success());
        assertFalse(FeishuChannel.parseResponse("{\"msg\":\"missing\"}").success());
    }
}
