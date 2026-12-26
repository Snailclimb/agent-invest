package com.agentinvest.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agentinvest.alert.AlertDeliveryLogService.ChannelDeliveryState;
import com.agentinvest.alert.entity.AlertDeliveryLogEntity;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AlertDeliveryLogServiceTest {

    @Test
    @DisplayName("collects channels that ever succeeded and channels whose latest attempt failed")
    void resolveChannelDeliveryState_readsEventLogsOnce() {
        List<AlertDeliveryLogEntity> logs = List.of(
                log("feishu", "FAILED"),
                log("wecom", "SENT"),
                log("dispatcher", "FAILED"),
                log("feishu", "SENT"));

        ChannelDeliveryState state = AlertDeliveryLogService.resolveChannelDeliveryState(logs);

        assertThat(state.sentChannelIds()).containsExactlyInAnyOrder("feishu", "wecom");
        assertThat(state.latestFailedChannelIds()).containsExactlyInAnyOrder("dispatcher");
    }

    @Test
    @DisplayName("treats a channel as failed only while its latest attempt is still a failure")
    void resolveChannelDeliveryState_sentAfterFailure_noLongerFailed() {
        ChannelDeliveryState state = AlertDeliveryLogService.resolveChannelDeliveryState(List.of(
                log("feishu", "SENT"),
                log("wecom", "FAILED"),
                log("wecom", "SENT"),
                log("wecom", "SKIPPED")));

        assertThat(state.sentChannelIds()).containsExactlyInAnyOrder("feishu", "wecom");
        assertThat(state.latestFailedChannelIds()).isEmpty();
    }

    @Test
    @DisplayName("keeps a channel failed when its latest attempt failed after an earlier success")
    void resolveChannelDeliveryState_sentThenFailed_staysSentAndFailed() {
        ChannelDeliveryState state = AlertDeliveryLogService.resolveChannelDeliveryState(List.of(
                log("feishu", "SENT"),
                log("feishu", "FAILED")));

        assertThat(state.sentChannelIds()).containsExactly("feishu");
        assertThat(state.latestFailedChannelIds()).containsExactly("feishu");
    }

    @Test
    @DisplayName("ignores blank channel ids and returns immutable sets")
    void resolveChannelDeliveryState_blankChannel_ignoredAndImmutable() {
        ChannelDeliveryState state = AlertDeliveryLogService.resolveChannelDeliveryState(List.of(
                log(" ", "FAILED"),
                log(null, "SENT"),
                log("wecom", "SKIPPED")));

        assertThat(state.sentChannelIds()).isEmpty();
        assertThat(state.latestFailedChannelIds()).isEmpty();
        assertThatThrownBy(() -> state.sentChannelIds().add("feishu"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> state.latestFailedChannelIds().add("feishu"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private AlertDeliveryLogEntity log(String channelId, String status) {
        AlertDeliveryLogEntity log = new AlertDeliveryLogEntity();
        log.setChannelId(channelId);
        log.setStatus(status);
        return log;
    }
}
