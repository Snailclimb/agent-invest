package com.agentinvest.controller;

import com.agentinvest.agent.core.model.AgentMessage;
import com.agentinvest.agent.application.AgentOrchestrator;
import com.agentinvest.agent.application.AnalysisSession;
import com.agentinvest.analysis.AnalysisReportService;
import com.agentinvest.analysis.AnalysisExecutionService;
import com.agentinvest.analysis.AnalysisEvidenceQueryService;
import com.agentinvest.analysis.AnalysisSessionDomainService;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.vo.AnalysisSessionVO;
import com.agentinvest.analysis.vo.AnalysisEvidenceSnapshotVO;
import com.agentinvest.analysis.vo.AnalysisSessionSummaryVO;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.PageResult;
import com.agentinvest.common.result.Result;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.InputValidator;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.form.analysis.InitiateForm;
import com.agentinvest.skill.SkillDomainService;
import com.agentinvest.skill.vo.SkillUsageReviewVO;
import com.agentinvest.vo.analysis.InitiateResponse;
import com.agentinvest.vo.analysis.AnalysisSessionStatusVO;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.beans.factory.annotation.Value;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 分析控制器
 * 处理分析任务的发起和 SSE 流式推送
 */
@Slf4j
@lombok.RequiredArgsConstructor
@RestController
@RequestMapping("/api/analysis")
public class AnalysisController {

    private final AgentOrchestrator orchestrator;
    private final AnalysisSessionDomainService analysisSessionService;
    private final AnalysisExecutionService executionService;
    private final AnalysisReportService analysisReportService;
    private final AnalysisEvidenceQueryService analysisEvidenceQueryService;
    private final SkillDomainService skillDomainService;
    private final com.agentinvest.analysis.AnalysisInitiationService initiationService;
    private final com.agentinvest.analysis.AnalysisTicketService tickets;
    private final com.agentinvest.analysis.AnalysisResumeService resumeService;

    @org.springframework.beans.factory.annotation.Autowired
    private com.agentinvest.config.SseHeartbeatScheduler heartbeats;

    @Value("${app.analysis.sse-timeout-ms:900000}")
    private Long sseTimeoutMs = 900_000L;

    /**
     * 发起分析请求（第一阶段：获取 ticket）
     */
    @PostMapping("/initiate")
    public Result<InitiateResponse> initiate(@Valid @RequestBody InitiateForm form) {
        var result = initiationService.initiate(StpUtils.getUserId(),
                new com.agentinvest.analysis.AnalysisInitiationService.Command(
                        form.getStockCode(), form.getQuery(), form.getStrategyId(), form.getTargetRoles()));
        return Result.success(new InitiateResponse(result.meetingId(), result.ticket(), result.analysisMode(),
                result.debaterCount(), result.debaterLabels()));
    }

    /**
     * SSE 流式推送（第二阶段：建立 SSE 连接）
     */
    @GetMapping(value = "/stream/{meetingId}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamAnalysis(
            @PathVariable("meetingId") String meetingId,
            @RequestParam("ticket") String ticket
    ) {
        String safeMeetingId = InputValidator.requireNonBlank(meetingId, "会话ID");
        String safeTicket = InputValidator.requireNonBlank(ticket, "ticket");
        if (!tickets.consumeTicket(safeTicket, safeMeetingId)) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "无效或已过期的 ticket");
        }
        AnalysisSession session = orchestrator.getSession(safeMeetingId);
        if (session == null) {
            throw new BusinessException(ResultCode.ANALYSIS_NOT_FOUND, "会话不存在");
        }

        SseConnection connection = createSseConnection(safeMeetingId, session);
        try {
            executionService.submit(session, connection.subscriber(), connection.closeStream());
            startHeartbeat(connection);
        } catch (RuntimeException error) {
            closeSseSubscription(connection.emitterClosed(), session, connection.subscriber(),
                    safeMeetingId, "submit", error);
            throw error;
        }
        return connection.emitter();
    }

    @PostMapping("/session/{meetingId}/cancel")
    public Result<com.agentinvest.analysis.vo.AnalysisResumeVO> cancel(
            @PathVariable("meetingId") String meetingId) {
        return Result.success(executionService.cancel(StpUtils.getUserId(),
                InputValidator.requireNonBlank(meetingId, "会话ID")));
    }

    @PostMapping("/session/{meetingId}/resume")
    public Result<com.agentinvest.analysis.vo.AnalysisResumeVO> prepareResume(
            @PathVariable("meetingId") String meetingId,
            @RequestParam(defaultValue = "0") long after) {
        return Result.success(resumeService.prepare(StpUtils.getUserId(),
                InputValidator.requireNonBlank(meetingId, "会话ID"), after));
    }

    @GetMapping(value = "/stream/{meetingId}/resume", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter resumeAnalysis(
            @PathVariable("meetingId") String meetingId,
            @RequestParam("ticket") String ticket,
            @RequestParam(defaultValue = "0") long after) {
        String safeMeetingId = InputValidator.requireNonBlank(meetingId, "会话ID");
        AnalysisSession session = resumeService.consume(safeMeetingId,
                InputValidator.requireNonBlank(ticket, "ticket"), after);
        SseConnection connection = createSseConnection(safeMeetingId, session);
        try {
            if (executionService.resume(session, after, connection.subscriber())) {
                connection.closeStream().run();
            } else {
                startHeartbeat(connection);
            }
        } catch (IllegalArgumentException error) {
            // The buffer may expire after the ticket was issued. Send a protocol-level error,
            // since EventSource cannot inspect a JSON error response.
            try {
                connection.emitter().send(SseEmitter.event().name("stream-unavailable")
                        .data(java.util.Map.of("message", error.getMessage())));
            } catch (java.io.IOException sendError) {
                log.debug("analysis_resume_notice_failed meetingId={}", safeMeetingId);
            } finally {
                connection.closeStream().run();
            }
        } catch (RuntimeException error) {
            connection.closeStream().run();
            throw error;
        }
        return connection.emitter();
    }

    private SseConnection createSseConnection(String meetingId, AnalysisSession session) {
        AtomicBoolean emitterClosed = new AtomicBoolean(false);
        SseEmitter emitter = new SseEmitter(sseTimeoutMs);
        AtomicReference<java.util.concurrent.ScheduledFuture<?>> heartbeat = new AtomicReference<>();
        Runnable stopHeartbeat = () -> {
            var task = heartbeat.getAndSet(null);
            if (task != null) task.cancel(false);
        };
        AtomicReference<Consumer<AgentMessage>> subscriberRef = new AtomicReference<>();
        Consumer<AgentMessage> streamSubscriber = message -> {
            if (emitterClosed.get()) return;
            try {
                emitter.send(SseEmitter.event()
                        .id(String.valueOf(message.getSequence()))
                        .name(resolveSseEventName(message))
                        .data(message));
                if (isTerminalMessage(message)) {
                    closeStream(emitter, emitterClosed, session, subscriberRef.get(), meetingId, stopHeartbeat);
                }
            } catch (Exception e) {
                if (emitterClosed.compareAndSet(false, true)) {
                    stopHeartbeat.run();
                    session.removeSubscriber(subscriberRef.get());
                    log.warn("sse_send_client_disconnected meetingId={} type={} message={}",
                            meetingId, e.getClass().getSimpleName(), e.getMessage());
                    emitter.completeWithError(e);
                }
            }
        };
        subscriberRef.set(streamSubscriber);
        emitter.onTimeout(() -> {
            stopHeartbeat.run();
            closeSseSubscription(emitterClosed, session, streamSubscriber, meetingId, "timeout", null);
        });
        emitter.onCompletion(() -> {
            stopHeartbeat.run();
            closeSseSubscription(emitterClosed, session, streamSubscriber, meetingId, "completed", null);
        });
        emitter.onError(error -> {
            stopHeartbeat.run();
            closeSseSubscription(emitterClosed, session, streamSubscriber, meetingId, "error", error);
        });
        Runnable closeStream = () -> closeStream(
                emitter, emitterClosed, session, streamSubscriber, meetingId, stopHeartbeat);
        return new SseConnection(emitter, streamSubscriber, closeStream, emitterClosed, heartbeat, stopHeartbeat,
                session, meetingId);
    }

    private void startHeartbeat(SseConnection connection) {
        if (heartbeats == null || connection.emitterClosed().get()) return;
        connection.heartbeat().set(heartbeats.start(() -> {
            if (connection.emitterClosed().get()) return;
            try {
                connection.emitter().send(SseEmitter.event().comment("heartbeat"));
            } catch (Exception error) {
                connection.stopHeartbeat().run();
                closeSseSubscription(connection.emitterClosed(), connection.session(), connection.subscriber(),
                        connection.meetingId(), "heartbeat", error);
                connection.emitter().completeWithError(error);
            }
        }));
        if (connection.emitterClosed().get()) connection.stopHeartbeat().run();
    }

    private void closeStream(SseEmitter emitter, AtomicBoolean emitterClosed, AnalysisSession session,
            Consumer<AgentMessage> subscriber, String meetingId, Runnable stopHeartbeat) {
        stopHeartbeat.run();
        closeSseSubscription(emitterClosed, session, subscriber, meetingId, "finished", null);
        emitter.complete();
    }

    private boolean isTerminalMessage(AgentMessage message) {
        return message.getType() == AgentMessage.MessageType.SESSION_COMPLETE
                || message.getType() == AgentMessage.MessageType.SESSION_CANCELLED
                || (message.getType() == AgentMessage.MessageType.AGENT_ERROR && message.getRole() == null);
    }

    private record SseConnection(
            SseEmitter emitter,
            Consumer<AgentMessage> subscriber,
            Runnable closeStream,
            AtomicBoolean emitterClosed,
            AtomicReference<java.util.concurrent.ScheduledFuture<?>> heartbeat,
            Runnable stopHeartbeat,
            AnalysisSession session,
            String meetingId) {
    }

    private void closeSseSubscription(
            AtomicBoolean emitterClosed,
            AnalysisSession session,
            Consumer<AgentMessage> subscriber,
            String meetingId,
            String reason,
            Throwable error) {
        emitterClosed.set(true);
        session.removeSubscriber(subscriber);
        if (error == null) {
            log.info("sse_connection_closed meetingId={} reason={}", meetingId, reason);
        } else {
            log.warn("sse_connection_closed meetingId={} reason={}", meetingId, reason, error);
        }
    }

    /**
     * 获取分析会话状态
     */
    @GetMapping("/session/{sessionId}")
    public Result<AnalysisSessionStatusVO> getSession(@PathVariable("sessionId") String sessionId) {
        String safeSessionId = InputValidator.requireNonBlank(sessionId, "会话ID");
        Long userId = StpUtils.getUserId();
        AnalysisSessionEntity persisted = analysisSessionService.getBySessionIdAndUser(safeSessionId, userId);
        if (persisted != null) {
            return Result.success(AnalysisSessionStatusVO.from(persisted));
        }
        AnalysisSession session = orchestrator.getSession(safeSessionId);
        if (session == null) {
            throw new BusinessException(ResultCode.ANALYSIS_NOT_FOUND, "会话不存在");
        }
        if (!Objects.equals(userId, session.getContext().getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "会话不存在或无权限访问");
        }
        return Result.success(AnalysisSessionStatusVO.from(session));
    }

    /**
     * 归档查询（分页）
     */
    @GetMapping("/history")
    public Result<PageResult<AnalysisSessionVO>> getHistory(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize,
            @RequestParam(required = false) String stockCode,
            @RequestParam(required = false) String sessionStatus,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startTime,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endTime
    ) {
        Long userId = StpUtils.getUserId();
        Integer safePageNum = pageNum == null || pageNum < 1 ? 1 : pageNum;
        Integer safePageSize = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 100);
        LocalDateTime startDateTime = startTime == null ? null : startTime.atStartOfDay();
        LocalDateTime endDateTime = endTime == null ? null : endTime.atTime(java.time.LocalTime.MAX);
        PageResult<AnalysisSessionVO> result = analysisSessionService.queryHistory(
                userId,
                safePageNum,
                safePageSize,
                stockCode,
                sessionStatus,
                startDateTime,
                endDateTime
        );
        return Result.success(result);
    }

    /** Returns recent analysis summaries without loading outputs or debate history. */
    @GetMapping("/history/summary")
    public Result<List<AnalysisSessionSummaryVO>> getHistorySummary(
            @RequestParam(defaultValue = "3") int limit) {
        Long userId = StpUtils.getUserId();
        return Result.success(analysisSessionService.queryRecentSummaries(
                userId, Math.clamp(limit, 1, 10)));
    }

    /** 返回当前用户拥有的会话工具证据快照。 */
    @GetMapping("/session/{sessionId}/evidence")
    public Result<AnalysisEvidenceSnapshotVO> getSessionEvidence(
            @PathVariable("sessionId") String sessionId) {
        String safeSessionId = InputValidator.requireNonBlank(sessionId, "会话ID");
        return Result.success(analysisEvidenceQueryService.getEvidence(safeSessionId, StpUtils.getUserId()));
    }

    /**
     * 删除指定会话
     */
    @DeleteMapping("/session/{sessionId}")
    public Result<Void> deleteSession(@PathVariable("sessionId") String sessionId) {
        Long userId = StpUtils.getUserId();
        analysisSessionService.deleteBySessionIdAndUserId(
                InputValidator.requireNonBlank(sessionId, "会话ID"), userId);
        return Result.success();
    }

    /**
     * 删除指定股票的历史会话
     */
    @DeleteMapping("/history/{stockCode}")
    public Result<Integer> deleteHistoryByStockCode(@PathVariable("stockCode") String stockCode) {
        Long userId = StpUtils.getUserId();
        String safeStockCode = InputValidator.requireNonBlank(stockCode, "股票代码");
        Integer deletedCount = analysisSessionService.deleteByUserIdAndStockCode(userId, safeStockCode);
        return Result.success(deletedCount);
    }

    /**
     * 导出 Markdown 报告（含 Skill 使用复盘）
     */
    @GetMapping("/report/{sessionId}/markdown")
    public Result<String> exportMarkdownReport(@PathVariable("sessionId") String sessionId) {
        String safeSessionId = InputValidator.requireNonBlank(sessionId, "会话ID");
        Long userId = StpUtils.getUserId();
        String markdown = analysisReportService.buildMarkdownReport(safeSessionId, userId);
        return Result.success(markdown);
    }

    /**
     * 获取 Skill 使用复盘
     */
    @GetMapping("/report/{sessionId}/skill-review")
    public Result<SkillUsageReviewVO> getSkillReview(@PathVariable("sessionId") String sessionId) {
        String safeSessionId = InputValidator.requireNonBlank(sessionId, "会话ID");
        Long userId = StpUtils.getUserId();
        AnalysisSessionEntity session = analysisSessionService.getBySessionIdAndUser(safeSessionId, userId);
        if (session == null) {
            throw new BusinessException(ResultCode.FORBIDDEN, "会话不存在或无权限访问");
        }
        SkillUsageReviewVO review = skillDomainService.getSessionSkillUsageReview(safeSessionId);
        return Result.success(review);
    }

    private String resolveSseEventName(AgentMessage message) {
        if (message == null || message.getType() == null) {
            return "agent-message";
        }
        return switch (message.getType()) {
            case AGENT_STATUS -> "agent-status";
            case AGENT_ERROR -> message.getRole() == null ? "session-error" : "agent-role-error";
            case SESSION_COMPLETE -> "session-complete";
            case SESSION_CANCELLED -> "session-cancelled";
            default -> "agent-message";
        };
    }

}
