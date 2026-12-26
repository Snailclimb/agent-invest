package com.agentinvest.notification;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationDispatchReportTest {

    @Test
    void partialChannelFailure_isNotSuccessfulAndExposesFailedChannels() {
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("feishu", 1),
                NotificationDeliveryResult.failed("wecom", 3, "timeout")
        ));

        assertThat(report.success()).isFalse();
        assertThat(report.failedChannelIds()).containsExactly("wecom");
    }

    @Test
    void sentWithDisabledChannel_isSuccessful() {
        NotificationDispatchReport report = new NotificationDispatchReport(List.of(
                NotificationDeliveryResult.sent("feishu", 1),
                NotificationDeliveryResult.skipped("wecom", "channel_disabled")
        ));

        assertThat(report.success()).isTrue();
        assertThat(report.failedChannelIds()).isEmpty();
    }
}
