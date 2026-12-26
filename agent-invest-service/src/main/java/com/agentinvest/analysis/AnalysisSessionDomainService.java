package com.agentinvest.analysis;

import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.vo.AnalysisSessionVO;
import com.agentinvest.analysis.vo.AnalysisSessionSummaryVO;
import com.agentinvest.common.result.PageResult;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.List;
import java.util.Optional;

/**
 * 分析会话领域服务接口
 * 定义分析会话的核心业务操作
 */
public interface AnalysisSessionDomainService {

    /**
     * 幂等性结果类型
     */
    enum IdempotentResult {
        CREATED,      // 新创建
        EXISTING,     // 已存在
        COMPLETED     // 已完成（可直接返回结果）
    }

    /**
     * 幂等性创建结果
     */
    record IdempotentCreateResult(
            IdempotentResult result,
            AnalysisSessionEntity session
    ) {
        public boolean isNewlyCreated() {
            return result == IdempotentResult.CREATED;
        }

        public boolean isCompleted() {
            return result == IdempotentResult.COMPLETED;
        }

        public Optional<Map<String, Object>> getExistingOutputs() {
            if (session != null && session.getOutputs() != null) {
                return Optional.of(session.getOutputs());
            }
            return Optional.empty();
        }
    }

    /**
     * 幂等性创建会话（推荐使用）
     * 如果 sessionId 已存在，返回已有会话而不是重新创建
     *
     * @param context 分析上下文
     * @return 幂等性结果和会话实体
     */
    IdempotentCreateResult getOrCreateSession(AnalysisContext context);

    /**
     * 创建会话
     *
     * @param context 分析上下文
     */
    void createSession(AnalysisContext context);

    /**
     * 标记会话为运行中
     *
     * @param sessionId 会话ID
     */
    boolean markRunning(String sessionId);

    /**
     * 标记会话为已完成
     *
     * @param context 分析上下文
     */
    boolean markCompleted(AnalysisContext context);

    /**
     * 标记会话为失败
     *
     * @param context      分析上下文
     * @param errorMessage 错误信息
     */
    boolean markFailed(AnalysisContext context, String errorMessage);

    /** Claims the terminal state for the owner of a CREATED or RUNNING session. */
    boolean markCancelled(AnalysisContext context);

    /**
     * 只能在终态事务提交后调用的旁路处理。
     * @return 同步观点核验是否准入决策记忆；无结果或失败时返回 false
     */
    boolean afterCompleted(AnalysisContext context);

    void afterFailed(AnalysisContext context, String errorMessage);

    /** 原子过期一批未启动会话，返回本次取得终态所有权的 ID。 */
    List<String> expireCreatedSessions();

    List<String> expireRunningSessions();

    /**
     * 查询历史会话（分页）
     *
     * @param userId        用户ID
     * @param pageNum       页码
     * @param pageSize      每页大小
     * @param stockCode     股票代码（可选）
     * @param sessionStatus 会话状态（可选）
     * @param startTime     开始时间（可选）
     * @param endTime       结束时间（可选）
     * @return 分页结果
     */
    PageResult<AnalysisSessionVO> queryHistory(
            Long userId,
            Integer pageNum,
            Integer pageSize,
            String stockCode,
            String sessionStatus,
            LocalDateTime startTime,
            LocalDateTime endTime
    );

    /** Returns recent sessions using a projection that excludes large JSON columns. */
    List<AnalysisSessionSummaryVO> queryRecentSummaries(Long userId, int limit);

    /**
     * 根据会话ID和用户ID获取会话
     *
     * @param sessionId 会话ID
     * @param userId    用户ID
     * @return 会话实体
     */
    AnalysisSessionEntity getBySessionIdAndUser(String sessionId, Long userId);

    /**
     * 根据用户ID和股票代码删除会话
     *
     * @param userId    用户ID
     * @param stockCode 股票代码
     * @return 删除的记录数
     */
    Integer deleteByUserIdAndStockCode(Long userId, String stockCode);

    /**
     * 根据会话ID和用户ID删除会话
     *
     * @param sessionId 会话ID
     * @param userId    用户ID
     */
    void deleteBySessionIdAndUserId(String sessionId, Long userId);
}
