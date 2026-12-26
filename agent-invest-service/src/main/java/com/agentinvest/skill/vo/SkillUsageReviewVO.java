package com.agentinvest.skill.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SkillUsageReviewVO {

    private String sessionId;
    private Integer totalSkills;
    private Integer directPromptCount;
    private Integer skillBoxCount;
    private Integer loadedCount;
    private Integer referencedCount;
    private List<SkillUsageAuditVO> audits;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SkillUsageAuditVO {
        private String skillName;
        private Integer skillVersion;
        private String roleCode;
        private String injectionMode;
        private Boolean registered;
        private Boolean loadRequested;
        private Boolean loadSucceeded;
        private Boolean referencedInOutput;
        private List<String> appliedSteps;
        private String missingReason;
    }
}
