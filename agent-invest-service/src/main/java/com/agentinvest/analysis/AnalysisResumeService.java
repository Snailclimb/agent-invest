package com.agentinvest.analysis;

import com.agentinvest.agent.application.AgentOrchestrator;
import com.agentinvest.agent.application.AnalysisSession;
import com.agentinvest.analysis.vo.AnalysisResumeVO;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Reattaches observers only: it never starts work or consumes analysis admission quota. */
@Service
@RequiredArgsConstructor
public class AnalysisResumeService {
    static final Set<String> TERMINAL = Set.of("COMPLETED", "FAILED", "CANCELLED");
    private final AgentOrchestrator orchestrator;
    private final AnalysisSessionDomainService sessions;
    private final AnalysisTicketService tickets;

    public AnalysisResumeVO prepare(Long userId, String sessionId, long after) {
        if (after < 0) throw new BusinessException(ResultCode.BAD_REQUEST, "无效的分析事件游标");
        var persisted = sessions.getBySessionIdAndUser(sessionId, userId);
        if (persisted == null) throw new BusinessException(ResultCode.NOT_FOUND, "会话不存在或无权限访问");
        if (TERMINAL.contains(persisted.getSessionStatus())) {
            return terminalResult(persisted);
        }
        AnalysisSession session = orchestrator.getSession(sessionId);
        if (session == null) {
            throw new BusinessException(ResultCode.ANALYSIS_NOT_FOUND, "本机恢复期已结束，请在分析记录中确认任务状态");
        }
        if (!Objects.equals(userId, session.getContext().getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "会话不存在或无权限访问");
        }
        try {
            session.validateReplayCursor(after);
        } catch (AnalysisSession.ReplayExpiredException ex) {
            throw new BusinessException(ResultCode.ANALYSIS_REPLAY_EXPIRED, ex.getMessage());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ResultCode.BAD_REQUEST, ex.getMessage());
        }
        // A lost initial request is not permission to start the task again.
        String ticket = null;
        if (!"CREATED".equals(persisted.getSessionStatus())) {
            ticket = UUID.randomUUID().toString();
            tickets.saveTicket(ticket, binding(sessionId, after), Duration.ofSeconds(30));
        }
        return new AnalysisResumeVO(sessionId, persisted.getSessionStatus(), ticket,
                persisted.getUserQuery(), persisted.getAnalysisMode(), session.getContext().getTargetRoles(), null);
    }

    static AnalysisResumeVO terminalResult(com.agentinvest.analysis.entity.AnalysisSessionEntity persisted) {
        return new AnalysisResumeVO(persisted.getId(), persisted.getSessionStatus(), null,
                persisted.getUserQuery(), persisted.getAnalysisMode(), null, persisted.getOutputs());
    }

    public AnalysisSession consume(String sessionId, String ticket, long after) {
        if (!tickets.consumeTicket(ticket, binding(sessionId, after))) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "无效或已过期的恢复凭证");
        }
        AnalysisSession session = orchestrator.getSession(sessionId);
        if (session == null) throw new BusinessException(ResultCode.ANALYSIS_NOT_FOUND, "本机恢复期已结束");
        return session;
    }

    private String binding(String sessionId, long after) {
        return "resume:" + sessionId + ":" + after;
    }
}
