package com.agentinvest.analysis.entity;

import com.agentinvest.agent.core.model.debate.DebateRound;
import com.agentinvest.analysis.mybatis.JsonbTypeHandler;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.apache.ibatis.type.JdbcType;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * analysis_session 表实体
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "analysis_session", autoResultMap = true)
public class AnalysisSessionEntity {

    @TableId(type = IdType.INPUT)
    private String id;

    private Long userId;

    private String stockCode;

    private String stockName;

    private Long strategyId;

    private String userQuery;

    private String sessionStatus;

    private String analysisMode;

    @TableField(typeHandler = JsonbTypeHandler.class, jdbcType = JdbcType.OTHER)
    private Map<String, Object> outputs;

    @TableField(typeHandler = JsonbTypeHandler.class, jdbcType = JdbcType.OTHER)
    private List<DebateRound> debateHistory;

    @TableField(value = "tool_evidence", select = false,
            typeHandler = JsonbTypeHandler.class, jdbcType = JdbcType.OTHER)
    private List<?> toolEvidence;

    private Integer totalTokens;

    private java.math.BigDecimal totalCost;

    private LocalDateTime startedAt;

    private LocalDateTime completedAt;

    private LocalDateTime createdAt;
}
