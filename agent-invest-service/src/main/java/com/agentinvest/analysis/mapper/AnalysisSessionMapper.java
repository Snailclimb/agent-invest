package com.agentinvest.analysis.mapper;

import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.vo.AnalysisSessionSummaryVO;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface AnalysisSessionMapper extends BaseMapper<AnalysisSessionEntity> {

    List<String> expireCreatedSessions(@Param("cutoff") java.time.LocalDateTime cutoff,
                                      @Param("completedAt") java.time.LocalDateTime completedAt,
                                      @Param("limit") int limit);

    List<String> expireRunningSessions(@Param("cutoff") java.time.LocalDateTime cutoff,
                                      @Param("completedAt") java.time.LocalDateTime completedAt,
                                      @Param("limit") int limit);

    List<AnalysisSessionSummaryVO> selectRecentSummaries(
            @Param("userId") Long userId, @Param("limit") int limit);

    AnalysisSessionEntity selectEvidenceSession(
            @Param("sessionId") String sessionId, @Param("userId") Long userId);
}
