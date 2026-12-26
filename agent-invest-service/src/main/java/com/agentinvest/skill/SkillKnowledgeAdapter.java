package com.agentinvest.skill;

import com.agentinvest.agent.core.port.SkillKnowledgePort;
import com.agentinvest.agent.core.port.SkillKnowledgePort.SkillLoadResult;
import com.agentinvest.agent.core.port.SkillKnowledgePort.SkillSnapshot;
import com.agentinvest.agent.core.port.SkillKnowledgePort.SkillUsageAuditRecord;
import com.agentinvest.skill.entity.SessionSkillUsageAuditEntity;
import com.agentinvest.skill.entity.SkillEntity;
import io.agentscope.core.skill.AgentSkill;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 适配器：将 service 模块的 SkillEntity 转换为 agent 模块的 AgentSkill
 *
 * 实现 agent 模块定义的 SkillKnowledgePort 端口接口，
 * 跨模块适配遵循六边形架构的端口-适配器模式。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SkillKnowledgeAdapter implements SkillKnowledgePort {

    private static final String SOURCE = "knowledge_skill";

    private final SkillDomainService skillDomainService;

    @Override
    public SkillLoadResult loadSkillKnowledgeForStrategy(Long strategyId) {
        List<SkillEntity> entities = skillDomainService.loadSkillsForStrategy(strategyId);
        if (entities.isEmpty()) {
            return SkillLoadResult.empty();
        }

        List<AgentSkill> skills = new ArrayList<>();
        List<SkillSnapshot> snapshots = new ArrayList<>();
        for (int i = 0; i < entities.size(); i++) {
            SkillEntity entity = entities.get(i);
            AgentSkill agentSkill = toAgentSkill(entity);
            skills.add(agentSkill);
            snapshots.add(new SkillSnapshot(
                    entity.getId(),
                    entity.getName(),
                    entity.getVersion(),
                    SOURCE,
                    agentSkill.getSkillId(),
                    i,
                    entity.getApplicableRoles()
            ));
        }

        log.info("skills_loaded_for_strategy strategyId={} count={}", strategyId, skills.size());
        return new SkillLoadResult(skills, snapshots);
    }

    @Override
    public void persistSessionSkillSnapshots(String sessionId, List<SkillSnapshot> snapshots) {
        skillDomainService.persistSessionSkillSnapshotsByMetadata(sessionId, snapshots);
    }

    @Override
    public void persistSkillUsageAudits(String sessionId, List<SkillUsageAuditRecord> audits) {
        if (sessionId == null || sessionId.isBlank() || audits == null || audits.isEmpty()) return;
        skillDomainService.persistSkillUsageAudits(sessionId,
                audits.stream()
                        .filter(audit -> audit.getSkillId() != null)
                        .map(this::toAuditEntity)
                        .toList());
    }

    private SessionSkillUsageAuditEntity toAuditEntity(SkillUsageAuditRecord record) {
        return SessionSkillUsageAuditEntity.builder()
                .roleCode(record.getRoleCode())
                .skillId(record.getSkillId())
                .skillName(record.getSkillName())
                .skillVersion(record.getSkillVersion())
                .agentSkillId(record.getAgentSkillId())
                .source(record.getSource())
                .priority(record.getPriority())
                .injectionMode(record.getInjectionMode())
                .registered(record.isRegistered())
                .loadRequested(record.isLoadRequested())
                .loadSucceeded(record.getLoadSucceeded())
                .loadToolCallId(record.getLoadToolCallId())
                .loadPath(record.getLoadPath())
                .referencedInOutput(record.getReferencedInOutput())
                .appliedSteps(record.getAppliedSteps() != null ? record.getAppliedSteps() : List.of())
                .missingReason(record.getMissingReason())
                .createdAt(java.time.LocalDateTime.now())
                .updatedAt(java.time.LocalDateTime.now())
                .build();
    }

    private AgentSkill toAgentSkill(SkillEntity entity) {
        return new AgentSkill(
                entity.getName(),
                entity.getDescription(),
                entity.getSkillContent(),
                null,
                SOURCE
        );
    }
}
