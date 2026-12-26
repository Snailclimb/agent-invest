package com.agentinvest.skill.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Skill 使用效果统计 VO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SkillUsageStatsVO {

    private Long skillId;
    private String skillName;
    private Integer days;

    // 总体聚合
    private Integer assignedCount;
    private Integer directPromptCount;
    private Integer skillBoxCount;
    private Integer loadRequestedCount;
    private Integer loadSucceededCount;
    private Integer referencedCount;

    /** 加载率 = loadSucceededCount / skillBoxCount，只看 SKILL_BOX 模式 */
    private Double loadRate;
    /** 输出体现率 = referencedCount / assignedCount */
    private Double referenceRate;

    // 角色维度
    private List<RoleStatsItem> roleStats;

    // 缺失原因分布
    private List<MissingReasonItem> missingReasonStats;

    // 最近审计记录
    private List<RecentAuditItem> recentAudits;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RoleStatsItem {
        private String roleCode;
        private Integer assignedCount;
        private Integer referencedCount;
        private Double referenceRate;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MissingReasonItem {
        private String reason;
        private String reasonLabel;
        private Integer count;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RecentAuditItem {
        private String sessionId;
        private String roleCode;
        private String injectionMode;
        private Boolean referencedInOutput;
        private List<String> appliedSteps;
        private String missingReason;
        private LocalDateTime createdAt;
    }
}
