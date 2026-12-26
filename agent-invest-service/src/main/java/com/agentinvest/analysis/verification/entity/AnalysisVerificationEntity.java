package com.agentinvest.analysis.verification.entity;

import com.agentinvest.analysis.mybatis.JsonbTypeHandler;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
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
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "analysis_verification", autoResultMap = true)
public class AnalysisVerificationEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long verdictId;

    private String sessionId;

    private Long userId;

    private String stockCode;

    private String status;

    /** 每次结果写入递增，独立于时间戳精度。 */
    @Builder.Default
    private Long version = 0L;

    private LocalDateTime verifyAt;

    private LocalDateTime verifiedAt;

    private BigDecimal entryPrice;

    private BigDecimal closePrice;

    private BigDecimal maxPrice;

    private BigDecimal minPrice;

    private BigDecimal returnPct;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal benchmarkReturnPct;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal excessReturnPct;

    private Boolean directionHit;

    private Boolean targetHit;

    private Boolean stopLossHit;

    private BigDecimal score;

    @TableField(typeHandler = JsonbTypeHandler.class, jdbcType = JdbcType.OTHER)
    private Map<String, Object> detail;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String errorMessage;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
