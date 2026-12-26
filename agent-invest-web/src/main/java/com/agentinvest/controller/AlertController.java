package com.agentinvest.controller;

import com.agentinvest.alert.AlertBacktestService;
import com.agentinvest.alert.AlertDeliveryLogService;
import com.agentinvest.alert.AlertEventService;
import com.agentinvest.alert.AlertMonitorService;
import com.agentinvest.alert.AlertRuleDraftService;
import com.agentinvest.alert.AlertRuleDraftService.AlertRuleDraft;
import com.agentinvest.alert.AlertRuleManagementService;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.agentinvest.alert.AlertRuleManagementService.AlertRuleCommand;
import com.agentinvest.alert.AlertRuleService;
import com.agentinvest.alert.entity.AlertDeliveryLogEntity;
import com.agentinvest.alert.entity.AlertEventEntity;
import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.PageResult;
import com.agentinvest.common.result.Result;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.form.alert.AlertDraftFromWatchPointForm;
import com.agentinvest.form.alert.AlertRuleForm;
import com.agentinvest.form.alert.ToggleAlertRuleForm;
import com.agentinvest.form.alert.ToggleScheduledNotificationForm;
import com.agentinvest.monitor.ScheduledNotificationLastEvent;
import com.agentinvest.monitor.ScheduledNotificationOverviewService;
import com.agentinvest.monitor.ScheduledNotificationTask;
import com.agentinvest.monitor.ScheduledNotificationTaskOverview;
import com.agentinvest.vo.alert.AlertBacktestVO;
import com.agentinvest.vo.alert.AlertDeliveryLogVO;
import com.agentinvest.vo.alert.AlertEventVO;
import com.agentinvest.vo.alert.AlertRuleDraftVO;
import com.agentinvest.vo.alert.AlertRuleVO;
import com.agentinvest.vo.alert.ScheduledNotificationLastEventVO;
import com.agentinvest.vo.alert.ScheduledNotificationTaskVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/alerts")
@RequiredArgsConstructor
public class AlertController {

    private static final Set<String> ALERT_EVENT_RULE_TYPES = Set.of(
            AlertMonitorService.RULE_TYPE_PRICE,
            AlertMonitorService.RULE_TYPE_TECHNICAL
    );
    private static final Set<String> WATCHLIST_EVENT_RULE_TYPES = Set.of(
            ScheduledNotificationTask.WATCHLIST_DAILY_REPORT.ruleType(),
            ScheduledNotificationTask.WATCHLIST_RISK_SCAN.ruleType()
    );
    private static final String EVENT_SCOPE_ALL = "ALL";
    private static final String EVENT_SCOPE_ALERT = "ALERT";
    private static final String EVENT_SCOPE_WATCHLIST = "WATCHLIST";
    private static final long DEFAULT_PAGE_SIZE = 50L;
    private static final long MAX_PAGE_SIZE = 100L;

    private final AlertRuleService alertRuleService;
    private final AlertRuleManagementService alertRuleManagementService;
    private final AlertRuleDraftService alertRuleDraftService;
    private final AlertEventService alertEventService;
    private final AlertDeliveryLogService alertDeliveryLogService;
    private final AlertBacktestService alertBacktestService;
    private final ScheduledNotificationOverviewService scheduledNotificationOverviewService;

    @GetMapping("/rules")
    public Result<PageResult<AlertRuleVO>> listRules(
            @RequestParam(value = "stockCode", required = false) String stockCode,
            @RequestParam(value = "pageNum", defaultValue = "1") long pageNum,
            @RequestParam(value = "pageSize", defaultValue = "50") long pageSize
    ) {
        Long userId = StpUtils.getUserId();
        LambdaQueryWrapper<AlertRuleEntity> wrapper = new LambdaQueryWrapper<AlertRuleEntity>()
                .eq(AlertRuleEntity::getUserId, userId)
                .orderByDesc(AlertRuleEntity::getCreatedAt);
        if (stockCode != null && !stockCode.isBlank()) {
            wrapper.in(AlertRuleEntity::getStockCode, stockCodeVariants(stockCode));
        }

        Page<AlertRuleEntity> page = alertRuleService.page(
                new Page<>(normalizePageNumber(pageNum), normalizePageSize(pageSize)), wrapper);
        return Result.success(PageResult.of(
                page.getCurrent(),
                page.getSize(),
                page.getTotal(),
                page.getRecords().stream().map(this::toRuleVO).toList()
        ));
    }

    @PostMapping("/rules")
    public Result<AlertRuleVO> createRule(@Valid @RequestBody AlertRuleForm form) {
        AlertRuleEntity rule = alertRuleManagementService.create(
                StpUtils.getUserId(), toRuleCommand(form));
        return Result.success(toRuleVO(rule));
    }

    @PostMapping("/draft-from-watch-point")
    public Result<AlertRuleDraftVO> draftFromWatchPoint(
            @Valid @RequestBody AlertDraftFromWatchPointForm form) {
        AlertRuleDraft draft = alertRuleDraftService.buildDraft(
                form.getStockCode(), form.getStockName(), form.getWatchPoint());
        return Result.success(toDraftVO(draft));
    }

    @PutMapping("/rules/{ruleId}")
    public Result<AlertRuleVO> updateRule(@PathVariable("ruleId") Long ruleId,
                                          @Valid @RequestBody AlertRuleForm form) {
        AlertRuleEntity rule = alertRuleManagementService.update(
                StpUtils.getUserId(), ruleId, toRuleCommand(form));
        return Result.success(toRuleVO(rule));
    }

    @PutMapping("/rules/{ruleId}/toggle")
    public Result<AlertRuleVO> toggleRule(@PathVariable("ruleId") Long ruleId,
                                          @Valid @RequestBody ToggleAlertRuleForm form) {
        AlertRuleEntity rule = alertRuleManagementService.toggle(
                StpUtils.getUserId(), ruleId, form.getEnabled());
        return Result.success(toRuleVO(rule));
    }

    @PutMapping("/rules/{ruleId}/reset")
    public Result<Void> resetRule(@PathVariable("ruleId") Long ruleId) {
        alertRuleManagementService.reset(StpUtils.getUserId(), ruleId);
        return Result.success();
    }

    @DeleteMapping("/rules/{ruleId}")
    public Result<Void> deleteRule(@PathVariable("ruleId") Long ruleId) {
        alertRuleManagementService.delete(StpUtils.getUserId(), ruleId);
        return Result.success();
    }

    @GetMapping("/rules/{ruleId}/backtest")
    public Result<AlertBacktestVO> backtestRule(
            @PathVariable("ruleId") Long ruleId,
            @RequestParam(value = "days", defaultValue = "250") int days
    ) {
        AlertRuleEntity rule = alertRuleManagementService.requireOwned(StpUtils.getUserId(), ruleId);
        AlertBacktestService.BacktestResult result = alertBacktestService.backtest(rule, days);
        return Result.success(toBacktestVO(result));
    }

    @GetMapping("/events")
    public Result<PageResult<AlertEventVO>> listEvents(
            @RequestParam(value = "stockCode", required = false) String stockCode,
            @RequestParam(value = "eventScope", required = false) String eventScope,
            @RequestParam(value = "pageNum", defaultValue = "1") long pageNum,
            @RequestParam(value = "pageSize", defaultValue = "50") long pageSize
    ) {
        Long userId = StpUtils.getUserId();
        String scope = normalizeEventScope(eventScope);
        LambdaQueryWrapper<AlertEventEntity> wrapper = new LambdaQueryWrapper<AlertEventEntity>()
                .eq(AlertEventEntity::getUserId, userId)
                .orderByDesc(AlertEventEntity::getCreatedAt);
        applyEventScopeFilter(wrapper, scope);
        if (!EVENT_SCOPE_WATCHLIST.equals(scope) && stockCode != null && !stockCode.isBlank()) {
            wrapper.in(AlertEventEntity::getStockCode, stockCodeVariants(stockCode));
        }

        Page<AlertEventEntity> page = alertEventService.page(
                new Page<>(normalizePageNumber(pageNum), normalizePageSize(pageSize)), wrapper);
        Map<Long, List<AlertDeliveryLogEntity>> deliveryLogs = loadDeliveryLogsByEventId(page.getRecords());
        return Result.success(PageResult.of(
                page.getCurrent(),
                page.getSize(),
                page.getTotal(),
                page.getRecords().stream()
                        .map(event -> toEventVO(event, resolveDeliveryStatus(event, deliveryLogs.get(event.getId()))))
                        .toList()
        ));
    }

    /** Returns a lightweight recent-event list without count or delivery-log queries. */
    @GetMapping("/events/recent")
    public Result<List<AlertEventVO>> listRecentEvents(
            @RequestParam(value = "limit", defaultValue = "3") int limit) {
        Long userId = StpUtils.getUserId();
        int safeLimit = Math.clamp(limit, 1, 10);
        return Result.success(alertEventService.listRecent(userId, safeLimit).stream()
                .map(event -> toEventVO(event, null))
                .toList());
    }

    @DeleteMapping("/events/{eventId}")
    public Result<Void> deleteEvent(@PathVariable("eventId") Long eventId) {
        alertEventService.deleteOwnedEvent(eventId, StpUtils.getUserId());
        return Result.success();
    }

    @GetMapping("/scheduled-notifications")
    public Result<List<ScheduledNotificationTaskVO>> listScheduledNotifications() {
        Long userId = StpUtils.getUserId();
        return Result.success(scheduledNotificationOverviewService.listOverviews(userId)
                .stream()
                .map(this::toScheduledNotificationVO)
                .toList());
    }

    @PutMapping("/scheduled-notifications/{taskId}/toggle")
    public Result<ScheduledNotificationTaskVO> toggleScheduledNotification(
            @PathVariable("taskId") String taskId,
            @Valid @RequestBody ToggleScheduledNotificationForm form) {
        ScheduledNotificationTask task = ScheduledNotificationTask.require(taskId);
        Long userId = StpUtils.getUserId();
        ScheduledNotificationTaskOverview overview =
                scheduledNotificationOverviewService.setEnabled(userId, task, form.getEnabled());
        return Result.success(toScheduledNotificationVO(overview));
    }

    @GetMapping("/events/{eventId}/delivery-logs")
    public Result<List<AlertDeliveryLogVO>> listDeliveryLogs(@PathVariable("eventId") Long eventId) {
        Long userId = StpUtils.getUserId();
        AlertEventEntity event = alertEventService.getById(eventId);
        if (event == null || !userId.equals(event.getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "预警事件不存在");
        }

        List<AlertDeliveryLogEntity> logs = alertDeliveryLogService.list(
                new LambdaQueryWrapper<AlertDeliveryLogEntity>()
                        .eq(AlertDeliveryLogEntity::getEventId, eventId)
                        .orderByAsc(AlertDeliveryLogEntity::getCreatedAt)
        );
        return Result.success(logs.stream().map(this::toDeliveryLogVO).toList());
    }

    private String normalizeEventScope(String eventScope) {
        String scope = eventScope == null ? "" : eventScope.trim().toUpperCase();
        return scope.isBlank() ? EVENT_SCOPE_ALL : scope;
    }

    private void applyEventScopeFilter(LambdaQueryWrapper<AlertEventEntity> wrapper, String scope) {
        if (EVENT_SCOPE_ALL.equals(scope)) {
            return;
        }
        if (EVENT_SCOPE_ALERT.equals(scope)) {
            wrapper.in(AlertEventEntity::getRuleType, ALERT_EVENT_RULE_TYPES);
            return;
        }
        if (EVENT_SCOPE_WATCHLIST.equals(scope)) {
            wrapper.in(AlertEventEntity::getRuleType, WATCHLIST_EVENT_RULE_TYPES);
            return;
        }
        throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的记录类型: " + scope);
    }

    private Map<Long, List<AlertDeliveryLogEntity>> loadDeliveryLogsByEventId(List<AlertEventEntity> events) {
        if (events == null || events.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Long> eventIds = events.stream().map(AlertEventEntity::getId).toList();
        return alertDeliveryLogService.list(new LambdaQueryWrapper<AlertDeliveryLogEntity>()
                        .in(AlertDeliveryLogEntity::getEventId, eventIds))
                .stream()
                .collect(Collectors.groupingBy(AlertDeliveryLogEntity::getEventId));
    }

    private String resolveDeliveryStatus(AlertEventEntity event, List<AlertDeliveryLogEntity> logs) {
        return com.agentinvest.notification.DeliveryStatus.resolve(Boolean.TRUE.equals(event.getDelivered()),
                logs == null ? List.of() : logs.stream().map(AlertDeliveryLogEntity::getStatus).toList()).name();
    }

    private long normalizePageNumber(long pageNum) {
        return Math.max(pageNum, 1L);
    }

    private long normalizePageSize(long pageSize) {
        if (pageSize < 1L) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(pageSize, MAX_PAGE_SIZE);
    }

    private List<String> stockCodeVariants(String stockCode) {
        String normalized = StockCodeNormalizer.normalizeStockCode(stockCode);
        // 查询兼容历史规则和事件；新规则已在业务层统一存储带交易所前缀的代码。
        if (normalized.matches("(?:sh|sz)[0-9]{6}")) {
            String digits = normalized.substring(2);
            return List.of(normalized, digits, digits + "." + normalized.substring(0, 2));
        }
        return List.of(normalized);
    }

    private AlertRuleCommand toRuleCommand(AlertRuleForm form) {
        return new AlertRuleCommand(
                form.getStockCode(),
                form.getStockName(),
                form.getRuleType(),
                form.getConditionType(),
                form.getTargetValue(),
                form.getEnabled(),
                form.getRepeatable(),
                form.getCooldownMinutes(),
                form.getRemark(),
                form.getExpireAt()
        );
    }

    private AlertRuleDraftVO toDraftVO(AlertRuleDraft draft) {
        return AlertRuleDraftVO.builder()
                .stockCode(draft.stockCode())
                .stockName(draft.stockName())
                .ruleType(draft.ruleType())
                .conditionType(draft.conditionType())
                .targetValue(draft.targetValue())
                .remark(draft.remark())
                .sourceText(draft.sourceText())
                .confidence(draft.confidence())
                .suggestionReason(draft.suggestionReason())
                .build();
    }

    private AlertRuleVO toRuleVO(AlertRuleEntity rule) {
        return AlertRuleVO.builder()
                .id(rule.getId())
                .userId(rule.getUserId())
                .stockCode(rule.getStockCode())
                .stockName(rule.getStockName())
                .ruleType(rule.getRuleType())
                .conditionType(rule.getConditionType())
                .targetValue(rule.getTargetValue())
                .enabled(rule.getEnabled())
                .triggered(rule.getTriggered())
                .triggeredAt(rule.getTriggeredAt())
                .triggeredValue(rule.getTriggeredValue())
                .repeatable(rule.getRepeatable())
                .cooldownMinutes(rule.getCooldownMinutes())
                .remark(rule.getRemark())
                .expireAt(rule.getExpireAt())
                .createdAt(rule.getCreatedAt())
                .updatedAt(rule.getUpdatedAt())
                .build();
    }

    private AlertEventVO toEventVO(AlertEventEntity event, String deliveryStatus) {
        return AlertEventVO.builder()
                .id(event.getId())
                .ruleId(event.getRuleId())
                .userId(event.getUserId())
                .stockCode(event.getStockCode())
                .stockName(event.getStockName())
                .ruleType(event.getRuleType())
                .title(event.getTitle())
                .message(event.getMessage())
                .currentValue(event.getCurrentValue())
                .thresholdValue(event.getThresholdValue())
                .severity(event.getSeverity())
                .delivered(event.getDelivered())
                .deliveryStatus(deliveryStatus)
                .deliveredAt(event.getDeliveredAt())
                .createdAt(event.getCreatedAt())
                .build();
    }

    private AlertDeliveryLogVO toDeliveryLogVO(AlertDeliveryLogEntity log) {
        return AlertDeliveryLogVO.builder()
                .id(log.getId())
                .eventId(log.getEventId())
                .ruleId(log.getRuleId())
                .userId(log.getUserId())
                .stockCode(log.getStockCode())
                .channelId(log.getChannelId())
                .status(log.getStatus())
                .attempts(log.getAttempts())
                .errorMessage(log.getErrorMessage())
                .deliveredAt(log.getDeliveredAt())
                .createdAt(log.getCreatedAt())
                .build();
    }

    private ScheduledNotificationTaskVO toScheduledNotificationVO(
            ScheduledNotificationTaskOverview overview) {
        return ScheduledNotificationTaskVO.builder()
                .taskId(overview.taskId())
                .taskName(overview.taskName())
                .description(overview.description())
                .enabled(overview.enabled())
                .cronExpression(overview.cronExpression())
                .timezone(overview.timezone())
                .scheduleText(overview.scheduleText())
                .nextRunAt(overview.nextRunAt())
                .readinessStatus(overview.readinessStatus())
                .readinessText(overview.readinessText())
                .lastEvent(toScheduledNotificationLastEventVO(overview.lastEvent()))
                .build();
    }

    private ScheduledNotificationLastEventVO toScheduledNotificationLastEventVO(
            ScheduledNotificationLastEvent lastEvent) {
        if (lastEvent == null) {
            return null;
        }
        return ScheduledNotificationLastEventVO.builder()
                .id(lastEvent.id())
                .title(lastEvent.title())
                .delivered(lastEvent.delivered())
                .deliveredAt(lastEvent.deliveredAt())
                .createdAt(lastEvent.createdAt())
                .build();
    }

    private AlertBacktestVO toBacktestVO(AlertBacktestService.BacktestResult result) {
        return AlertBacktestVO.builder()
                .supported(result.supported())
                .message(result.message())
                .days(result.days())
                .sampleCount(result.sampleCount())
                .triggerCount(result.triggerCount())
                .averageReturns(result.averageReturns())
                .triggers(result.triggers().stream()
                        .map(trigger -> AlertBacktestVO.TriggerVO.builder()
                                .date(trigger.date())
                                .close(trigger.close())
                                .triggerValue(trigger.triggerValue())
                                .forwardReturns(trigger.forwardReturns())
                                .build())
                        .toList())
                .build();
    }
}
