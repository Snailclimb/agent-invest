package com.agentinvest.agent.infrastructure.persistence.mapper;

import com.agentinvest.agent.infrastructure.persistence.entity.LlmUsageLogEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public interface LlmUsageLogMapper extends BaseMapper<LlmUsageLogEntity> {

    @Select("""
            <script>
            SELECT
                COALESCE(provider_id, '') AS "providerId",
                COALESCE(model_name, '') AS "modelName",
                COALESCE(agent_role, '') AS "agentRole",
                COUNT(*) AS "callCount",
                COALESCE(SUM(CASE WHEN UPPER(status) IN ('COMPLETED', 'SUCCESS') THEN 1 ELSE 0 END), 0)
                    AS "successCount",
                COALESCE(SUM(CASE WHEN UPPER(status) IN ('COMPLETED', 'SUCCESS') THEN 0 ELSE 1 END), 0)
                    AS "failureCount",
                COALESCE(SUM(CASE WHEN fallback_used IS TRUE THEN 1 ELSE 0 END), 0) AS "fallbackCount",
                CAST(COALESCE(AVG(duration_ms), 0) AS NUMERIC(18, 2)) AS "avgDurationMs",
                COALESCE(SUM(input_tokens), 0) AS "inputTokens",
                COALESCE(SUM(output_tokens), 0) AS "outputTokens",
                CAST(COALESCE(SUM(cost_estimate), 0) AS NUMERIC(18, 4)) AS "costEstimate",
                COALESCE(SUM(CASE WHEN usage_estimated IS TRUE AND usage_method &lt;&gt; 'UNKNOWN_INCOMPLETE' THEN 1 ELSE 0 END), 0)
                    AS "estimatedCallCount",
                COALESCE(SUM(CASE WHEN usage_estimated IS FALSE THEN 1 ELSE 0 END), 0)
                    AS "providerUsageCallCount",
                COALESCE(SUM(CASE WHEN usage_method = 'UNKNOWN_INCOMPLETE' THEN 1 ELSE 0 END), 0)
                    AS "unknownUsageCallCount",
                COALESCE(SUM(CASE WHEN cost_estimate IS NULL THEN 1 ELSE 0 END), 0)
                    AS "unknownCostCallCount"
            FROM llm_usage_log
            <where>
                <if test="startTime != null">
                    created_at &gt;= #{startTime}
                </if>
                <if test="endTime != null">
                    AND created_at &lt;= #{endTime}
                </if>
            </where>
            GROUP BY COALESCE(provider_id, ''), COALESCE(model_name, ''), COALESCE(agent_role, '')
            ORDER BY COUNT(*) DESC, COALESCE(provider_id, ''), COALESCE(agent_role, '')
            </script>
            """)
    List<QualitySummaryRow> selectQualitySummaries(
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime);

    class QualitySummaryRow {
        private String providerId;
        private String modelName;
        private String agentRole;
        private Long callCount;
        private Long successCount;
        private Long failureCount;
        private Long fallbackCount;
        private BigDecimal avgDurationMs;
        private Long inputTokens;
        private Long outputTokens;
        private BigDecimal costEstimate;
        private Long estimatedCallCount;
        private Long providerUsageCallCount;
        private Long unknownUsageCallCount;
        private Long unknownCostCallCount;

        public Long getUnknownUsageCallCount() { return unknownUsageCallCount; }
        public void setUnknownUsageCallCount(Long value) { unknownUsageCallCount = value; }
        public Long getUnknownCostCallCount() { return unknownCostCallCount; }
        public void setUnknownCostCallCount(Long value) { unknownCostCallCount = value; }

        public String getProviderId() {
            return providerId;
        }

        public void setProviderId(String providerId) {
            this.providerId = providerId;
        }

        public String getModelName() {
            return modelName;
        }

        public void setModelName(String modelName) {
            this.modelName = modelName;
        }

        public String getAgentRole() {
            return agentRole;
        }

        public void setAgentRole(String agentRole) {
            this.agentRole = agentRole;
        }

        public Long getCallCount() {
            return callCount;
        }

        public void setCallCount(Long callCount) {
            this.callCount = callCount;
        }

        public Long getSuccessCount() {
            return successCount;
        }

        public void setSuccessCount(Long successCount) {
            this.successCount = successCount;
        }

        public Long getFailureCount() {
            return failureCount;
        }

        public void setFailureCount(Long failureCount) {
            this.failureCount = failureCount;
        }

        public Long getFallbackCount() {
            return fallbackCount;
        }

        public void setFallbackCount(Long fallbackCount) {
            this.fallbackCount = fallbackCount;
        }

        public BigDecimal getAvgDurationMs() {
            return avgDurationMs;
        }

        public void setAvgDurationMs(BigDecimal avgDurationMs) {
            this.avgDurationMs = avgDurationMs;
        }

        public Long getInputTokens() {
            return inputTokens;
        }

        public void setInputTokens(Long inputTokens) {
            this.inputTokens = inputTokens;
        }

        public Long getOutputTokens() {
            return outputTokens;
        }

        public void setOutputTokens(Long outputTokens) {
            this.outputTokens = outputTokens;
        }

        public BigDecimal getCostEstimate() {
            return costEstimate;
        }

        public void setCostEstimate(BigDecimal costEstimate) {
            this.costEstimate = costEstimate;
        }

        public Long getEstimatedCallCount() {
            return estimatedCallCount;
        }

        public void setEstimatedCallCount(Long estimatedCallCount) {
            this.estimatedCallCount = estimatedCallCount;
        }

        public Long getProviderUsageCallCount() {
            return providerUsageCallCount;
        }

        public void setProviderUsageCallCount(Long providerUsageCallCount) {
            this.providerUsageCallCount = providerUsageCallCount;
        }
    }
}
