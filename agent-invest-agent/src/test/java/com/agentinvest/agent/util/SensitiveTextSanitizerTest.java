package com.agentinvest.agent.util;

import com.agentinvest.common.util.SensitiveTextSanitizer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SensitiveTextSanitizerTest {

    @Test
    void masksCommonCredentialShapesBeforeCreatingPreview() {
        String raw = "{\"api_key\":\"sk-1234567890abcdef\","
                + "\"authorization\":\"Bearer bearer-secret\","
                + "\"password\":\"plain-\\\"password\","
                + "\"env\":{\"TAVILY_API_KEY\":\"provider-secret\"},"
                + "\"clientSecret\":\"oauth-secret\","
                + "\"endpoint\":\"https://user:pass@example.com/api\"}";

        SensitiveTextSanitizer.SanitizedText sanitized = SensitiveTextSanitizer.sanitize(raw, 4096);

        assertFalse(sanitized.text().contains("1234567890abcdef"));
        assertFalse(sanitized.text().contains("bearer-secret"));
        assertFalse(sanitized.text().contains("plain-"));
        assertFalse(sanitized.text().contains("provider-secret"));
        assertFalse(sanitized.text().contains("oauth-secret"));
        assertFalse(sanitized.text().contains("user:pass@"));
        assertTrue(sanitized.text().contains("***"));
        assertFalse(sanitized.truncated());
        assertEquals(64, sanitized.sha256().length());
    }

    @Test
    void hashesTheFullSanitizedTextEvenWhenPreviewIsTruncated() {
        SensitiveTextSanitizer.SanitizedText first = SensitiveTextSanitizer.sanitize("abcdefghij", 5);
        SensitiveTextSanitizer.SanitizedText second = SensitiveTextSanitizer.sanitize("abcdefghij", 10);

        assertEquals("abcde", first.text());
        assertTrue(first.truncated());
        assertEquals(first.sha256(), second.sha256());
    }
}
