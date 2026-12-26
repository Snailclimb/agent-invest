package com.agentinvest.skill;

import com.agentinvest.skill.entity.SessionSkillUsageAuditEntity;
import com.agentinvest.skill.entity.SkillEntity;
import com.agentinvest.skill.entity.SkillHistoryEntity;
import com.agentinvest.skill.vo.SkillUsageReviewVO;
import com.agentinvest.skill.vo.SkillUsageStatsVO;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public interface SkillDomainService {

    SkillEntity getSkillById(Long id);

    SkillEntity getVisibleSkillById(Long id, Long userId);

    /**
     * 当前用户可见（本人 + 系统预置）的启用技能列表：单次查询，只取列表所需列，
     * 顺序与查询结果一致。installed 只对系统预置技能可能为 true。
     */
    List<SkillListItem> listVisibleSkills(Long userId);

    SkillEntity createSkill(SkillEntity entity);

    SkillEntity updateSkill(Long id, Long userId, SkillEntity entity);

    void deleteSkill(Long id, Long userId);

    SkillEntity getActiveSkill(Long id);

    List<SkillEntity> loadSkillsForStrategy(Long strategyId);

    void persistSessionSkillSnapshots(String sessionId, List<SkillEntity> skills);

    void persistSessionSkillSnapshotsByMetadata(
            String sessionId,
            List<com.agentinvest.agent.core.port.SkillKnowledgePort.SkillSnapshot> snapshots);

    List<Long> getSkillIdsByStrategyId(Long strategyId);

    void bindSkillsToStrategy(Long strategyId, List<Long> skillIds);

    SkillEntity installSystemSkill(Long systemSkillId, Long userId);

    void persistSkillUsageAudits(String sessionId, List<SessionSkillUsageAuditEntity> audits);

    List<SessionSkillUsageAuditEntity> getSkillUsageAuditsBySessionId(String sessionId);

    SkillUsageReviewVO getSessionSkillUsageReview(String sessionId);

    List<SkillHistoryEntity> getSkillHistory(Long skillId, Long userId);

    SkillHistoryEntity getSkillHistoryVersion(Long skillId, Integer version, Long userId);

    SkillEntity rollbackSkill(Long skillId, Integer targetVersion, Long userId);

    SkillUsageStatsVO getSkillUsageStats(Long skillId, Long userId, Integer days);

    List<Long> mapToUserSkillIds(List<Long> skillIds, Long userId);

    /**
     * 技能列表项的不可变快照：只含列表所需字段，不持有实体。
     */
    record SkillListItem(Long id, String name, String description, List<String> tags,
                         boolean system, boolean installed, Integer version,
                         LocalDateTime updatedAt, List<String> applicableRoles) {

        /**
         * 集合字段在构造时做防御快照，保证任何构造路径得到的列表都不可变；null 保持 null。
         */
        public SkillListItem {
            tags = tags == null ? null : Collections.unmodifiableList(new ArrayList<>(tags));
            applicableRoles = applicableRoles == null ? null
                    : Collections.unmodifiableList(new ArrayList<>(applicableRoles));
        }

        /**
         * 拷贝实体的列表字段；installed 只对系统预置技能生效。
         */
        public static SkillListItem from(SkillEntity entity, boolean installed) {
            boolean system = entity.getUserId() == null;
            return new SkillListItem(entity.getId(), entity.getName(), entity.getDescription(),
                    entity.getTags(), system, system && installed, entity.getVersion(),
                    entity.getUpdatedAt(), entity.getApplicableRoles());
        }
    }
}
