package com.agentinvest.agent.core.port;

import io.agentscope.core.skill.AgentSkill;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 知识技能端口接口
 * 从 service 模块加载与策略关联的 AgentSkill 列表
 */
public interface SkillKnowledgePort {

    record SkillSnapshot(Long skillId, String skillName, Integer skillVersion, String source,
                         String agentSkillId, Integer priority,
                         List<String> applicableRoles)
            implements Serializable {
        public SkillSnapshot {
            applicableRoles = applicableRoles == null ? null : List.copyOf(applicableRoles);
        }
    }

    record SkillLoadResult(List<AgentSkill> skills, List<SkillSnapshot> snapshots)
            implements Serializable {
        public SkillLoadResult {
            skills = skills == null ? null : List.copyOf(skills);
            snapshots = snapshots == null ? null : List.copyOf(snapshots);
        }

        public static SkillLoadResult empty() {
            return new SkillLoadResult(List.of(), List.of());
        }
    }

    /**
     * 技能使用审计记录（agent 模块执行期间在内存中积累，完成后统一持久化）
     * 使用可变类而非 record，因为审计字段在 agent 生命周期中被渐进填充。
     */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    class SkillUsageAuditRecord implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        private String roleCode;
        private Long skillId;
        private String skillName;
        private Integer skillVersion;
        private String agentSkillId;
        private String source;
        private Integer priority;
        private String injectionMode;
        private boolean registered;
        private boolean loadRequested;
        private Boolean loadSucceeded;
        private String loadToolCallId;
        private String loadPath;
        private Boolean referencedInOutput;
        private List<String> appliedSteps;
        private String missingReason;

        public String resolveMissingReason() {
            if ("SKILL_BOX".equals(injectionMode)) {
                if (!loadRequested) return "SKILL_BOX_NOT_LOADED";
                if (Boolean.FALSE.equals(loadSucceeded)) return "SKILL_LOAD_FAILED";
                if (loadSucceeded == null) return null;
            }
            return Boolean.FALSE.equals(referencedInOutput) ? "OUTPUT_NOT_REFERENCED" : null;
        }
    }

    /**
     * 按策略 ID 加载关联的 AgentSkill 和快照元数据
     *
     * @param strategyId 策略 ID
     * @return 加载结果（空结果而非 null）
     */
    SkillLoadResult loadSkillKnowledgeForStrategy(Long strategyId);

    /**
     * 持久化本次分析使用的技能快照
     *
     * @param sessionId 会话 ID
     * @param snapshots 技能快照列表
     */
    void persistSessionSkillSnapshots(String sessionId, List<SkillSnapshot> snapshots);

    /**
     * 持久化技能使用审计记录
     *
     * @param sessionId 会话 ID
     * @param audits    审计记录列表
     */
    void persistSkillUsageAudits(String sessionId, List<SkillUsageAuditRecord> audits);
}
