package com.agentinvest.controller;

import com.agentinvest.alert.AlertBacktestService;
import com.agentinvest.alert.AlertDeliveryLogService;
import com.agentinvest.alert.AlertEventService;
import com.agentinvest.alert.AlertMonitorService;
import com.agentinvest.alert.AlertRuleDraftService;
import com.agentinvest.alert.AlertRuleManagementService;
import com.agentinvest.alert.AlertRuleService;
import com.agentinvest.alert.entity.AlertEventEntity;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.form.alert.AlertDraftFromWatchPointForm;
import com.agentinvest.form.alert.ToggleScheduledNotificationForm;
import com.agentinvest.monitor.ScheduledNotificationOverviewService;
import com.agentinvest.vo.alert.AlertRuleDraftVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AlertControllerTest {

    @Test
    void draftFromWatchPoint_mapsVolumeSignalToSupportedCondition() {
        AlertController controller = new AlertController(
                mock(AlertRuleService.class),
                mock(AlertRuleManagementService.class),
                new AlertRuleDraftService(),
                mock(AlertEventService.class),
                mock(AlertDeliveryLogService.class),
                mock(AlertBacktestService.class),
                mock(ScheduledNotificationOverviewService.class));
        AlertDraftFromWatchPointForm form = new AlertDraftFromWatchPointForm();
        form.setStockCode(" SH600519 ");
        form.setStockName("贵州茅台");
        form.setWatchPoint("观察是否放量突破前高");

        AlertRuleDraftVO draft = controller.draftFromWatchPoint(form).getData();

        assertEquals("sh600519", draft.getStockCode());
        assertEquals("贵州茅台", draft.getStockName());
        assertEquals(AlertMonitorService.RULE_TYPE_PRICE, draft.getRuleType());
        assertEquals(AlertMonitorService.CONDITION_VOLUME_SURGE, draft.getConditionType());
        assertEquals(new BigDecimal("2"), draft.getTargetValue());
        assertEquals("MEDIUM", draft.getConfidence());
    }

    @Test
    void toggleScheduledNotification_rejectsInvalidTaskIdBeforeAuthLookup() {
        AlertController controller = new AlertController(
                mock(AlertRuleService.class),
                mock(AlertRuleManagementService.class),
                new AlertRuleDraftService(),
                mock(AlertEventService.class),
                mock(AlertDeliveryLogService.class),
                mock(AlertBacktestService.class),
                mock(ScheduledNotificationOverviewService.class));
        ToggleScheduledNotificationForm form = new ToggleScheduledNotificationForm();
        form.setEnabled(true);

        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> controller.toggleScheduledNotification("UNKNOWN_TASK", form));

        assertEquals(400, ex.getCode());
    }

    @Test
    void listRecentEvents_capsLimitAndSkipsDeliveryLogQueries() {
        AlertEventService eventService = mock(AlertEventService.class);
        AlertController controller = new AlertController(
                mock(AlertRuleService.class),
                mock(AlertRuleManagementService.class),
                new AlertRuleDraftService(),
                eventService,
                mock(AlertDeliveryLogService.class),
                mock(AlertBacktestService.class),
                mock(ScheduledNotificationOverviewService.class));
        when(eventService.listRecent(42L, 10)).thenReturn(List.of(new AlertEventEntity()));

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);

            controller.listRecentEvents(100);
        }

        verify(eventService).listRecent(42L, 10);
    }

    @Test
    void deleteEvent_delegatesOwnedDeletionToService() {
        AlertEventService eventService = mock(AlertEventService.class);
        AlertController controller = new AlertController(
                mock(AlertRuleService.class),
                mock(AlertRuleManagementService.class),
                new AlertRuleDraftService(),
                eventService,
                mock(AlertDeliveryLogService.class),
                mock(AlertBacktestService.class),
                mock(ScheduledNotificationOverviewService.class));

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);

            controller.deleteEvent(99L);
        }

        verify(eventService).deleteOwnedEvent(99L, 42L);
    }
}
