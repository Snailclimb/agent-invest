package com.agentinvest.vo.analysis;

import com.agentinvest.agent.application.AnalysisSession;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/** 会话公开状态；优先读取数据库，兼容尚在本机的运行对象。 */
@Data
@Builder
public class AnalysisSessionStatusVO {

    private String sessionId;
    private String status;
    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
    private Long duration;
    private String errorMessage;
    private String failureCode;

    public static AnalysisSessionStatusVO from(AnalysisSessionEntity session) {
        var outputs = session.getOutputs();
        LocalDateTime end = session.getCompletedAt() == null ? LocalDateTime.now() : session.getCompletedAt();
        return AnalysisSessionStatusVO.builder()
                .sessionId(session.getId())
                .status(session.getSessionStatus())
                .startedAt(session.getStartedAt())
                .completedAt(session.getCompletedAt())
                .duration(session.getStartedAt() == null ? 0L
                        : java.time.Duration.between(session.getStartedAt(), end).toMillis())
                .errorMessage(outputs != null && outputs.get("errorMessage") instanceof String message ? message : null)
                .failureCode(outputs != null && outputs.get("failureCode") instanceof String code ? code : null)
                .build();
    }


    public static AnalysisSessionStatusVO from(AnalysisSession session) {
        AnalysisSession.LifecycleSnapshot snapshot = session.getLifecycleSnapshot();
        return AnalysisSessionStatusVO.builder()
                .sessionId(session.getSessionId())
                .status(snapshot.status().name())
                .startedAt(snapshot.startedAt())
                .completedAt(snapshot.completedAt())
                .duration(session.getDuration(snapshot))
                .errorMessage(snapshot.errorMessage())
                .build();
    }
}
