package com.agentinvest.analysis.verification.entity;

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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "analysis_verdict", autoResultMap = true)
public class AnalysisVerdictEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String sessionId;

    private Long userId;

    private String stockCode;

    private String stockName;

    private Long strategyId;

    private String analysisMode;

    private String stance;

    private String action;

    private BigDecimal confidence;

    private Integer horizonDays;

    private BigDecimal entryPrice;

    private BigDecimal targetPrice;

    private BigDecimal stopLossPrice;

    private String coreThesis;

    @TableField(typeHandler = JsonbTypeHandler.class, jdbcType = JdbcType.OTHER)
    private List<String> riskPoints;

    @TableField(typeHandler = JsonbTypeHandler.class, jdbcType = JdbcType.OTHER)
    private List<String> watchPoints;

    @TableField(typeHandler = JsonbTypeHandler.class, jdbcType = JdbcType.OTHER)
    private Map<String, Object> dataSnapshot;

    private String extractionStatus;

    private String extractionError;

    private LocalDateTime createdAt;
}
