package com.agentinvest.notification.channel;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotificationResultTest {

    @Nested
    @DisplayName("ok()")
    class OkTests {

        @Test
        @DisplayName("creates successful result with channel ID")
        void ok_returnsSuccessTrue() {
            NotificationResult result = NotificationResult.ok("feishu");
            assertEquals("feishu", result.channelId());
            assertTrue(result.success());
            assertNull(result.errorMessage());
        }

        @Test
        @DisplayName("ok with different channel ID")
        void ok_differentChannelId() {
            NotificationResult result = NotificationResult.ok("wecom");
            assertEquals("wecom", result.channelId());
            assertTrue(result.success());
        }
    }

    @Nested
    @DisplayName("fail()")
    class FailTests {

        @Test
        @DisplayName("creates failed result with channel ID and error message")
        void fail_returnsSuccessFalse() {
            NotificationResult result = NotificationResult.fail("feishu", "connection timeout");
            assertEquals("feishu", result.channelId());
            assertFalse(result.success());
            assertEquals("connection timeout", result.errorMessage());
        }

        @Test
        @DisplayName("fail preserves null error message")
        void fail_nullErrorMessage() {
            NotificationResult result = NotificationResult.fail("wecom", null);
            assertEquals("wecom", result.channelId());
            assertFalse(result.success());
            assertNull(result.errorMessage());
        }

        @Test
        @DisplayName("fail with empty error message")
        void fail_emptyErrorMessage() {
            NotificationResult result = NotificationResult.fail("feishu", "");
            assertFalse(result.success());
            assertEquals("", result.errorMessage());
        }
    }
}
