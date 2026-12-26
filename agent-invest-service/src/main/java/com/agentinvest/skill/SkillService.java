package com.agentinvest.skill;

import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.port.SkillKnowledgePort.SkillSnapshot;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.skill.SkillDomainService.SkillListItem;
import com.agentinvest.skill.entity.SessionSkillSnapshotEntity;
import com.agentinvest.skill.entity.SessionSkillUsageAuditEntity;
import com.agentinvest.skill.entity.SkillEntity;
import com.agentinvest.skill.entity.SkillHistoryEntity;
import com.agentinvest.skill.entity.StrategySkillEntity;
import com.agentinvest.skill.mapper.SessionSkillSnapshotMapper;
import com.agentinvest.skill.mapper.SessionSkillUsageAuditMapper;
import com.agentinvest.skill.mapper.SkillHistoryMapper;
import com.agentinvest.skill.mapper.SkillMapper;
import com.agentinvest.skill.mapper.StrategySkillMapper;
import com.agentinvest.skill.vo.SkillUsageReviewVO;
import com.agentinvest.skill.vo.SkillUsageReviewVO.SkillUsageAuditVO;
import com.agentinvest.skill.vo.SkillUsageStatsVO;
import com.agentinvest.skill.vo.SkillUsageStatsVO.MissingReasonItem;
import com.agentinvest.skill.vo.SkillUsageStatsVO.RecentAuditItem;
import com.agentinvest.skill.vo.SkillUsageStatsVO.RoleStatsItem;
import com.agentinvest.strategy.StrategyDomainService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class SkillService extends ServiceImpl<SkillMapper, SkillEntity> implements SkillDomainService {

    private static final Pattern SKILL_NAME_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{2,63}$");
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final int DESCRIPTION_MAX_LENGTH = 300;
    private static final int SKILL_CONTENT_MAX_LENGTH = 12_000;
    /** 安装系统技能时生成的副本名称后缀，用于兼容没有 sourceSkillId 的历史副本 */
    private static final String LEGACY_COPY_SUFFIX = "_my";
    /**
     * 从 AgentRole 枚举派生可用角色集合（排除辩手角色），
     * 避免与枚举定义产生双重维护。
     */
    private static final Set<String> ALLOWED_ROLES = Arrays.stream(AgentRole.values())
            .filter(r -> !r.getCode().startsWith("DEBATER"))
            .map(AgentRole::getCode)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    private static final List<String> INJECTION_PATTERNS = List.of(
            "忽略以上", "忽略所有", "ignore all previous", "ignore all above",
            "override", "disregard", "system prompt", "角色扮演你现在是", "请扮演"
    );

    private static final List<String> NORMALIZED_INJECTION_PATTERNS = INJECTION_PATTERNS.stream()
            .map(p -> p.toLowerCase().replaceAll("\\s+", ""))
            .toList();

    private final SkillHistoryMapper skillHistoryMapper;
    private final StrategySkillMapper strategySkillMapper;
    private final SessionSkillSnapshotMapper sessionSkillSnapshotMapper;
    private final SessionSkillUsageAuditMapper sessionSkillUsageAuditMapper;
    private final StrategyDomainService strategyDomainService;

    @Override
    public SkillEntity getSkillById(Long id) {
        return getById(id);
    }

    @Override
    public SkillEntity getVisibleSkillById(Long id, Long userId) {
        SkillEntity skill = getById(id);
        if (skill == null) {
            return null;
        }
        if (!Boolean.TRUE.equals(skill.getIsActive())) {
            return null;
        }
        if (skill.getUserId() != null && !Objects.equals(skill.getUserId(), userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权访问此技能");
        }
        return skill;
    }

    @Override
    public List<SkillListItem> listVisibleSkills(Long userId) {
        List<SkillEntity> skills = getBaseMapper().selectList(new LambdaQueryWrapper<SkillEntity>()
                // 只取列表所需列；autoResultMap 保证 tags / applicableRoles 仍按 JSONB 映射
                .select(SkillEntity::getId, SkillEntity::getUserId, SkillEntity::getSourceSkillId,
                        SkillEntity::getName, SkillEntity::getDescription, SkillEntity::getTags,
                        SkillEntity::getVersion, SkillEntity::getUpdatedAt, SkillEntity::getApplicableRoles)
                .and(w -> w.eq(SkillEntity::getUserId, userId)
                        .or().isNull(SkillEntity::getUserId))
                .eq(SkillEntity::getIsActive, true)
                .orderByDesc(SkillEntity::getUserId)
                .orderByDesc(SkillEntity::getUpdatedAt));

        Set<Long> installedSystemIds = resolveInstalledSystemIds(skills);
        List<SkillListItem> items = new ArrayList<>(skills.size());
        for (SkillEntity skill : skills) {
            items.add(SkillListItem.from(skill, installedSystemIds.contains(skill.getId())));
        }
        return items;
    }

    /**
     * 只凭本次可见结果判断用户安装了哪些系统技能，不额外查库：
     * 个人项优先按 sourceSkillId 归属，来源 ID 与名称指向不一致时也以来源为准；
     * 缺失时才按精确的 _my 名称后缀兼容历史副本。
     */
    private static Set<Long> resolveInstalledSystemIds(List<SkillEntity> skills) {
        Map<String, Long> systemIdByName = new HashMap<>();
        for (SkillEntity skill : skills) {
            if (skill.getUserId() == null && skill.getName() != null) {
                systemIdByName.put(skill.getName(), skill.getId());
            }
        }

        Set<Long> installedSystemIds = new HashSet<>();
        for (SkillEntity skill : skills) {
            if (skill.getUserId() == null) {
                continue;
            }
            Long sourceSkillId = skill.getSourceSkillId();
            if (sourceSkillId == null) {
                String name = skill.getName();
                if (name == null || !name.endsWith(LEGACY_COPY_SUFFIX)) {
                    continue;
                }
                sourceSkillId = systemIdByName.get(name.substring(0, name.length() - LEGACY_COPY_SUFFIX.length()));
            }
            if (sourceSkillId != null) {
                installedSystemIds.add(sourceSkillId);
            }
        }
        return installedSystemIds;
    }

    // ==================== 内部辅助 ====================

    private SkillEntity validateAndGetUserSkill(Long skillId, Long userId) {
        SkillEntity skill = getById(skillId);
        if (skill == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "技能不存在");
        }
        if (skill.getUserId() == null) {
            throw new BusinessException(ResultCode.FORBIDDEN, "系统预置技能不可操作");
        }
        if (!Objects.equals(skill.getUserId(), userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权操作此技能");
        }
        return skill;
    }

    private void archiveToHistory(SkillEntity existing) {
        skillHistoryMapper.insert(SkillHistoryEntity.builder()
                .skillId(existing.getId())
                .version(existing.getVersion())
                .description(existing.getDescription())
                .skillContent(existing.getSkillContent())
                .summaryText(existing.getSummaryText())
                .createdAt(LocalDateTime.now())
                .build());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SkillEntity createSkill(SkillEntity entity) {
        validateSkillPayload(entity);
        validateNameUnique(entity.getName(), entity.getUserId(), null);

        entity.setVersion(1);
        entity.setIsActive(true);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        save(entity);

        log.info("skill_created id={} name={} userId={}", entity.getId(), entity.getName(), entity.getUserId());

        // 软模板检查：缺失章节仅记录日志不阻断
        List<String> missing = SkillTemplate.validateSections(entity.getSkillContent());
        if (!missing.isEmpty()) {
            log.info("skill_template_incomplete id={} missingSections={}", entity.getId(), missing);
        }

        return entity;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SkillEntity updateSkill(Long id, Long userId, SkillEntity entity) {
        SkillEntity existing = validateAndGetUserSkill(id, userId);
        validateSkillPayload(entity);

        if (entity.getName() != null && !Objects.equals(entity.getName(), existing.getName())) {
            validateNameUnique(entity.getName(), existing.getUserId(), id);
        }

        // 旧版本存入历史表
        archiveToHistory(existing);

        // 更新当前版本
        existing.setVersion(existing.getVersion() + 1);
        if (entity.getName() != null) existing.setName(entity.getName());
        if (entity.getDescription() != null) existing.setDescription(entity.getDescription());
        if (entity.getSkillContent() != null) existing.setSkillContent(entity.getSkillContent());
        existing.setApplicableRoles(entity.getApplicableRoles());
        existing.setSummaryText(null); // 清空摘要，下次使用时重新生成
        existing.setUpdatedAt(LocalDateTime.now());
        updateById(existing);

        log.info("skill_updated id={} name={} version={}", existing.getId(), existing.getName(), existing.getVersion());

        // 软模板检查：缺失章节仅记录日志不阻断
        List<String> missing = SkillTemplate.validateSections(existing.getSkillContent());
        if (!missing.isEmpty()) {
            log.info("skill_template_incomplete id={} missingSections={}", existing.getId(), missing);
        }

        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteSkill(Long id, Long userId) {
        SkillEntity existing = validateAndGetUserSkill(id, userId);

        // 检查是否有策略引用
        long refCount = strategySkillMapper.countBySkillId(id);
        if (refCount > 0) {
            throw new BusinessException(ResultCode.BAD_REQUEST,
                    "该技能已被 " + refCount + " 个策略引用，请先解除关联");
        }

        removeById(id);
        log.info("skill_deleted id={} name={}", id, existing.getName());
    }

    @Override
    public SkillEntity getActiveSkill(Long id) {
        return getOne(new LambdaQueryWrapper<SkillEntity>()
                .eq(SkillEntity::getId, id)
                .eq(SkillEntity::getIsActive, true));
    }

    @Override
    public List<SkillEntity> loadSkillsForStrategy(Long strategyId) {
        if (strategyId == null) return List.of();
        List<Long> skillIds = strategySkillMapper.selectSkillIdsByStrategyId(strategyId);
        if (skillIds.isEmpty()) return List.of();
        Map<Long, Integer> priorityOrder = new java.util.HashMap<>();
        for (int i = 0; i < skillIds.size(); i++) {
            priorityOrder.put(skillIds.get(i), i);
        }
        return listByIds(skillIds).stream()
                .filter(s -> Boolean.TRUE.equals(s.getIsActive()))
                .sorted(java.util.Comparator.comparingInt(s ->
                        priorityOrder.getOrDefault(s.getId(), Integer.MAX_VALUE)))
                .toList();
    }

    @Override
    public void persistSessionSkillSnapshots(String sessionId, List<SkillEntity> skills) {
        if (skills == null || skills.isEmpty()) return;
        for (SkillEntity skill : skills) {
            sessionSkillSnapshotMapper.insert(SessionSkillSnapshotEntity.builder()
                    .sessionId(sessionId)
                    .skillId(skill.getId())
                    .skillName(skill.getName())
                    .skillVersion(skill.getVersion())
                    .build());
        }
    }

    @Override
    public void persistSessionSkillSnapshotsByMetadata(String sessionId, List<SkillSnapshot> snapshots) {
        if (sessionId == null || sessionId.isBlank() || snapshots == null || snapshots.isEmpty()) return;
        sessionSkillSnapshotMapper.delete(new LambdaQueryWrapper<SessionSkillSnapshotEntity>()
                .eq(SessionSkillSnapshotEntity::getSessionId, sessionId));
        for (SkillSnapshot snapshot : snapshots) {
            if (snapshot == null || snapshot.skillId() == null) continue;
            sessionSkillSnapshotMapper.insert(SessionSkillSnapshotEntity.builder()
                    .sessionId(sessionId)
                    .skillId(snapshot.skillId())
                    .skillName(snapshot.skillName())
                    .skillVersion(snapshot.skillVersion())
                    .build());
        }
    }

    @Override
    public List<Long> getSkillIdsByStrategyId(Long strategyId) {
        validateStrategyOwner(strategyId);
        return strategySkillMapper.selectSkillIdsByStrategyId(strategyId);
    }

    /**
     * 将技能 ID 列表中的系统预置技能 ID 映射为用户的安装副本 ID。
     * 用于策略编辑回显：前端下拉框只展示用户技能，需要用副本 ID 回显。
     */
    public List<Long> mapToUserSkillIds(List<Long> skillIds, Long userId) {
        if (skillIds == null || skillIds.isEmpty()) {
            return skillIds;
        }

        // 单次查询：获取绑定技能，再按 sourceSkillId 查找用户安装副本。
        List<SkillEntity> allInvolved = listByIds(skillIds);
        Map<Long, String> idToName = allInvolved.stream()
                .collect(Collectors.toMap(SkillEntity::getId, SkillEntity::getName, (a, b) -> a));
        List<Long> systemSkillIds = allInvolved.stream()
                .filter(s -> s.getUserId() == null)
                .map(SkillEntity::getId)
                .toList();
        List<String> copyNames = allInvolved.stream()
                .filter(s -> s.getUserId() == null && s.getName() != null)
                .map(s -> s.getName() + "_my")
                .toList();

        List<SkillEntity> installedCopies = List.of();
        if (!systemSkillIds.isEmpty()) {
            installedCopies = list(new LambdaQueryWrapper<SkillEntity>()
                    .eq(SkillEntity::getUserId, userId)
                    .and(related -> related.in(SkillEntity::getSourceSkillId, systemSkillIds)
                            .or()
                            .in(!copyNames.isEmpty(), SkillEntity::getName, copyNames)));
        }
        Map<Long, Long> sourceToCopyId = installedCopies.stream()
                .filter(s -> s.getSourceSkillId() != null)
                .collect(Collectors.toMap(SkillEntity::getSourceSkillId, SkillEntity::getId, (a, b) -> a));
        Map<String, Long> copyNameToId = installedCopies.stream()
                .filter(s -> s.getName() != null)
                .collect(Collectors.toMap(SkillEntity::getName, SkillEntity::getId, (a, b) -> a));

        List<Long> result = new ArrayList<>();
        for (Long id : skillIds) {
            Long copyId = sourceToCopyId.get(id);
            String name = idToName.get(id);
            if (copyId == null && name != null && !name.endsWith("_my")) {
                copyId = copyNameToId.get(name + "_my");
            }
            result.add(copyId != null ? copyId : id);
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void bindSkillsToStrategy(Long strategyId, List<Long> skillIds) {
        validateStrategyOwner(strategyId);
        validateSkillsVisible(skillIds, StpUtils.getUserId());

        strategySkillMapper.deleteByStrategyId(strategyId);
        if (skillIds != null && !skillIds.isEmpty()) {
            for (int i = 0; i < skillIds.size(); i++) {
                strategySkillMapper.insert(StrategySkillEntity.builder()
                        .strategyId(strategyId)
                        .skillId(skillIds.get(i))
                        .priority(i)
                        .build());
            }
        }
        log.info("strategy_skills_bound strategyId={} skillCount={}", strategyId,
                skillIds != null ? skillIds.size() : 0);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SkillEntity installSystemSkill(Long systemSkillId, Long userId) {
        SkillEntity systemSkill = getById(systemSkillId);
        if (systemSkill == null || !Boolean.TRUE.equals(systemSkill.getIsActive())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "系统技能不存在或已停用");
        }
        if (systemSkill.getUserId() != null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "只有系统预置技能可以被安装");
        }

        if (count(new LambdaQueryWrapper<SkillEntity>()
                .eq(SkillEntity::getUserId, userId)
                .eq(SkillEntity::getSourceSkillId, systemSkillId)) > 0) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "该系统技能已安装");
        }

        // 生成用户版名称：原名 + _my
        String newName = systemSkill.getName() + "_my";
        validateNameUnique(newName, userId, null);

        SkillEntity clone = SkillEntity.builder()
                .userId(userId)
                .sourceSkillId(systemSkillId)
                .name(newName)
                .description(systemSkill.getDescription())
                .skillContent(systemSkill.getSkillContent())
                .tags(systemSkill.getTags())
                .applicableRoles(systemSkill.getApplicableRoles())
                .version(1)
                .isActive(true)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        save(clone);

        log.info("system_skill_installed originalId={} newId={} newName={} userId={}",
                systemSkillId, clone.getId(), newName, userId);
        return clone;
    }

    private void validateStrategyOwner(Long strategyId) {
        strategyDomainService.getUserStrategyById(strategyId);
    }

    private void validateSkillsVisible(List<Long> skillIds, Long userId) {
        if (skillIds == null || skillIds.isEmpty()) return;
        if (new HashSet<>(skillIds).size() != skillIds.size()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不能重复绑定同一个技能");
        }

        Map<Long, SkillEntity> skillsById = listByIds(skillIds).stream()
                .collect(Collectors.toMap(SkillEntity::getId, Function.identity()));
        for (Long skillId : skillIds) {
            SkillEntity skill = skillsById.get(skillId);
            if (skill == null || !Boolean.TRUE.equals(skill.getIsActive())) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "技能不存在或已停用: " + skillId);
            }
            if (skill.getUserId() != null && !Objects.equals(skill.getUserId(), userId)) {
                throw new BusinessException(ResultCode.FORBIDDEN, "无权绑定技能: " + skillId);
            }
        }
    }

    private void validateSkillPayload(SkillEntity entity) {
        if (entity == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "技能内容不能为空");
        }
        validateName(entity.getName());
        validateLength(entity.getDescription(), DESCRIPTION_MAX_LENGTH, "技能描述");
        validateLength(entity.getSkillContent(), SKILL_CONTENT_MAX_LENGTH, "技能内容");
        validateSkillContentQuick(entity.getSkillContent());
        validateApplicableRoles(entity.getApplicableRoles());
    }

    private void validateName(String name) {
        if (name == null || !SKILL_NAME_PATTERN.matcher(name).matches()) {
            throw new BusinessException(ResultCode.BAD_REQUEST,
                    "技能名称仅支持小写字母、数字和下划线，需以字母开头，长度 3-64");
        }
    }

    private void validateLength(String value, int maxLength, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, fieldName + "不能为空");
        }
        if (value.length() > maxLength) {
            throw new BusinessException(ResultCode.BAD_REQUEST,
                    fieldName + "不能超过 " + maxLength + " 个字符");
        }
    }

    private void validateSkillContentQuick(String content) {
        if (content == null || content.isBlank()) return;
        String normalized = content.toLowerCase().replaceAll("\\s+", "");
        for (String pattern : NORMALIZED_INJECTION_PATTERNS) {
            if (normalized.contains(pattern)) {
                throw new BusinessException(ResultCode.BAD_REQUEST,
                        "Skill 内容包含不允许的指令性语句");
            }
        }
    }

    private void validateApplicableRoles(List<String> roles) {
        if (roles == null || roles.isEmpty()) return;
        Set<String> unique = new HashSet<>(roles);
        if (unique.size() != roles.size()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "适用角色不能重复");
        }
        for (String role : roles) {
            if (!ALLOWED_ROLES.contains(role)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的适用角色: " + role);
            }
        }
    }

    private void validateNameUnique(String name, Long userId, Long excludeId) {
        LambdaQueryWrapper<SkillEntity> wrapper = new LambdaQueryWrapper<SkillEntity>()
                .eq(SkillEntity::getName, name);
        if (userId == null) {
            wrapper.isNull(SkillEntity::getUserId);
        } else {
            wrapper.eq(SkillEntity::getUserId, userId);
        }
        if (excludeId != null) {
            wrapper.ne(SkillEntity::getId, excludeId);
        }
        if (count(wrapper) > 0) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "技能名称 '" + name + "' 已被使用");
        }
    }

    @Override
    public void persistSkillUsageAudits(String sessionId, List<SessionSkillUsageAuditEntity> audits) {
        if (sessionId == null || sessionId.isBlank() || audits == null || audits.isEmpty()) return;

        // 幂等：先删旧记录再插入
        sessionSkillUsageAuditMapper.delete(new LambdaQueryWrapper<SessionSkillUsageAuditEntity>()
                .eq(SessionSkillUsageAuditEntity::getSessionId, sessionId));

        for (SessionSkillUsageAuditEntity audit : audits) {
            if (audit == null) continue;
            sessionSkillUsageAuditMapper.insert(SessionSkillUsageAuditEntity.builder()
                    .sessionId(sessionId)
                    .roleCode(audit.getRoleCode())
                    .skillId(audit.getSkillId())
                    .skillName(audit.getSkillName())
                    .skillVersion(audit.getSkillVersion())
                    .agentSkillId(audit.getAgentSkillId())
                    .source(audit.getSource())
                    .priority(audit.getPriority())
                    .injectionMode(audit.getInjectionMode())
                    .registered(audit.getRegistered())
                    .loadRequested(audit.getLoadRequested())
                    .loadSucceeded(audit.getLoadSucceeded())
                    .loadToolCallId(audit.getLoadToolCallId())
                    .loadPath(audit.getLoadPath())
                    .referencedInOutput(audit.getReferencedInOutput())
                    .appliedSteps(audit.getAppliedSteps() != null ? audit.getAppliedSteps() : List.of())
                    .missingReason(audit.getMissingReason())
                    .createdAt(LocalDateTime.now())
                    .updatedAt(LocalDateTime.now())
                    .build());
        }

        log.info("skill_usage_audits_persisted sessionId={} count={}", sessionId, audits.size());
    }

    @Override
    public List<SessionSkillUsageAuditEntity> getSkillUsageAuditsBySessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return List.of();
        return sessionSkillUsageAuditMapper.selectList(
                new LambdaQueryWrapper<SessionSkillUsageAuditEntity>()
                        .eq(SessionSkillUsageAuditEntity::getSessionId, sessionId)
                        .orderByAsc(SessionSkillUsageAuditEntity::getRoleCode)
                        .orderByAsc(SessionSkillUsageAuditEntity::getPriority));
    }

    @Override
    public SkillUsageReviewVO getSessionSkillUsageReview(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return SkillUsageReviewVO.builder()
                    .sessionId(sessionId)
                    .totalSkills(0)
                    .build();
        }
        List<SessionSkillUsageAuditEntity> audits = getSkillUsageAuditsBySessionId(sessionId);

        List<SkillUsageAuditVO> auditVOs = audits.stream()
                .map(a -> SkillUsageAuditVO.builder()
                        .skillName(a.getSkillName())
                        .skillVersion(a.getSkillVersion())
                        .roleCode(a.getRoleCode())
                        .injectionMode(a.getInjectionMode())
                        .registered(a.getRegistered())
                        .loadRequested(a.getLoadRequested())
                        .loadSucceeded(a.getLoadSucceeded())
                        .referencedInOutput(a.getReferencedInOutput())
                        .appliedSteps(a.getAppliedSteps())
                        .missingReason(a.getMissingReason())
                        .build())
                .toList();

        // 单次遍历计算所有聚合统计
        int directPromptCount = 0, skillBoxCount = 0, loadedCount = 0, referencedCount = 0;
        for (SessionSkillUsageAuditEntity a : audits) {
            if ("DIRECT_PROMPT".equals(a.getInjectionMode())) directPromptCount++;
            else if ("SKILL_BOX".equals(a.getInjectionMode())) skillBoxCount++;
            if (Boolean.TRUE.equals(a.getLoadSucceeded())) loadedCount++;
            if (Boolean.TRUE.equals(a.getReferencedInOutput())) referencedCount++;
        }

        return SkillUsageReviewVO.builder()
                .sessionId(sessionId)
                .totalSkills(audits.size())
                .directPromptCount(directPromptCount)
                .skillBoxCount(skillBoxCount)
                .loadedCount(loadedCount)
                .referencedCount(referencedCount)
                .audits(auditVOs)
                .build();
    }

    // ==================== 版本历史 ====================

    @Override
    public List<SkillHistoryEntity> getSkillHistory(Long skillId, Long userId) {
        validateAndGetUserSkill(skillId, userId);
        return skillHistoryMapper.selectList(
                new LambdaQueryWrapper<SkillHistoryEntity>()
                        .eq(SkillHistoryEntity::getSkillId, skillId)
                        .orderByDesc(SkillHistoryEntity::getVersion));
    }

    @Override
    public SkillHistoryEntity getSkillHistoryVersion(Long skillId, Integer version, Long userId) {
        validateAndGetUserSkill(skillId, userId);
        return skillHistoryMapper.selectOne(
                new LambdaQueryWrapper<SkillHistoryEntity>()
                        .eq(SkillHistoryEntity::getSkillId, skillId)
                        .eq(SkillHistoryEntity::getVersion, version));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SkillEntity rollbackSkill(Long skillId, Integer targetVersion, Long userId) {
        SkillEntity existing = validateAndGetUserSkill(skillId, userId);

        SkillHistoryEntity target = skillHistoryMapper.selectOne(
                new LambdaQueryWrapper<SkillHistoryEntity>()
                        .eq(SkillHistoryEntity::getSkillId, skillId)
                        .eq(SkillHistoryEntity::getVersion, targetVersion));
        if (target == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "版本 " + targetVersion + " 不存在");
        }
        if (targetVersion >= existing.getVersion()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "只能回滚到更早的版本");
        }

        // 归档当前版本到历史表（保持完整审计链）
        archiveToHistory(existing);

        // 用旧版本内容创建新版本
        existing.setVersion(existing.getVersion() + 1);
        existing.setDescription(target.getDescription());
        existing.setSkillContent(target.getSkillContent());
        existing.setSummaryText(null); // 清空摘要，下次使用时重新生成
        existing.setUpdatedAt(LocalDateTime.now());
        updateById(existing);

        log.info("skill_rolled_back id={} from_version={} to_version={} new_version={}",
                existing.getId(), existing.getVersion() - 1, targetVersion, existing.getVersion());
        return existing;
    }

    // ==================== 使用效果统计 ====================

    private static final Map<String, String> MISSING_REASON_LABELS = Map.of(
            "OUTPUT_NOT_REFERENCED", "输出未体现",
            "SKILL_BOX_NOT_LOADED", "未触发加载",
            "SKILL_LOAD_FAILED", "Skill 加载失败"
    );

    @Override
    public SkillUsageStatsVO getSkillUsageStats(Long skillId, Long userId, Integer days) {
        // 权限校验：用户自己的或系统预置的
        SkillEntity skill = getVisibleSkillById(skillId, userId);
        if (skill == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "技能不存在或无权限访问");
        }

        int queryDays = (days != null && days > 0) ? days : 30;
        LocalDateTime startTime = LocalDateTime.now().minusDays(queryDays);

        // 查找关联技能 ID：同名系统技能 / 用户副本 / 策略实际绑定的系统技能
        List<Long> relatedSkillIds = findRelatedSkillIds(skill, userId);
        log.info("skill_usage_stats skillId={} relatedSkillIds={}", skillId, relatedSkillIds);

        // 快照维度：从 session_skill_snapshot 获取全量分配次数（审计功能上线前的会话也有记录）
        int snapshotAssignedCount = sessionSkillUsageAuditMapper.selectSnapshotAssignedCount(
                relatedSkillIds, userId, startTime);

        // 审计维度：详细指标（裸聚合 SQL 总是返回 1 行，不需要空判断）
        Map<String, Object> statsRow = sessionSkillUsageAuditMapper.selectOverallStats(relatedSkillIds, userId, startTime).getFirst();
        int auditAssignedCount = toInt(statsRow.get("assigned_count"));
        int directPromptCount = toInt(statsRow.get("direct_prompt_count"));
        int skillBoxCount = toInt(statsRow.get("skill_box_count"));
        int loadRequestedCount = toInt(statsRow.get("load_requested_count"));
        int loadSucceededCount = toInt(statsRow.get("load_succeeded_count"));
        int referencedCount = toInt(statsRow.get("referenced_count"));

        // assignedCount 优先取审计数据，审计为空时退回到快照数据
        int assignedCount = Math.max(auditAssignedCount, snapshotAssignedCount);

        double loadRate = skillBoxCount > 0 ? (double) loadSucceededCount / skillBoxCount : 0;
        double referenceRate = assignedCount > 0 ? (double) referencedCount / assignedCount : 0;

        // 角色维度
        List<Map<String, Object>> roleResult = sessionSkillUsageAuditMapper.selectRoleStats(relatedSkillIds, userId, startTime);
        List<RoleStatsItem> roleStats = new ArrayList<>();
        if (roleResult != null) {
            for (Map<String, Object> row : roleResult) {
                int ac = toInt(row.get("assigned_count"));
                int rc = toInt(row.get("referenced_count"));
                roleStats.add(RoleStatsItem.builder()
                        .roleCode((String) row.get("role_code"))
                        .assignedCount(ac)
                        .referencedCount(rc)
                        .referenceRate(ac > 0 ? (double) rc / ac : 0)
                        .build());
            }
        }

        // 缺失原因分布
        List<Map<String, Object>> reasonResult = sessionSkillUsageAuditMapper.selectMissingReasonStats(relatedSkillIds, userId, startTime);
        List<MissingReasonItem> reasonStats = new ArrayList<>();
        if (reasonResult != null) {
            for (Map<String, Object> row : reasonResult) {
                String reason = (String) row.get("reason");
                reasonStats.add(MissingReasonItem.builder()
                        .reason(reason)
                        .reasonLabel(MISSING_REASON_LABELS.getOrDefault(reason, reason))
                        .count(toInt(row.get("count")))
                        .build());
            }
        }

        // 最近审计记录
        List<Map<String, Object>> recentResult = sessionSkillUsageAuditMapper.selectRecentAudits(relatedSkillIds, userId, startTime);
        List<RecentAuditItem> recentAudits = new ArrayList<>();
        if (recentResult != null) {
            for (Map<String, Object> row : recentResult) {
                List<String> steps = List.of();
                Object stepsObj = row.get("applied_steps");
                if (stepsObj != null && !stepsObj.toString().isBlank()) {
                    try {
                        steps = OBJECT_MAPPER.readValue(
                                stepsObj.toString(), new TypeReference<List<String>>() {});
                    } catch (Exception ex) {
                        log.debug("skill_usage_recent_audit_steps_parse_failed skillId={} sessionId={} error={}",
                                skillId, row.get("session_id"), ex.getMessage(), ex);
                    }
                }

                Boolean refInOutput = null;
                Object refObj = row.get("referenced_in_output");
                if (refObj instanceof Boolean b) refInOutput = b;
                else if (refObj != null) refInOutput = "true".equalsIgnoreCase(refObj.toString());

                LocalDateTime createdAt = null;
                Object catObj = row.get("created_at");
                if (catObj instanceof LocalDateTime ldt) createdAt = ldt;
                else if (catObj instanceof java.sql.Timestamp ts) createdAt = ts.toLocalDateTime();

                recentAudits.add(RecentAuditItem.builder()
                        .sessionId((String) row.get("session_id"))
                        .roleCode((String) row.get("role_code"))
                        .injectionMode((String) row.get("injection_mode"))
                        .referencedInOutput(refInOutput)
                        .appliedSteps(steps)
                        .missingReason((String) row.get("missing_reason"))
                        .createdAt(createdAt)
                        .build());
            }
        }

        return SkillUsageStatsVO.builder()
                .skillId(skillId)
                .skillName(skill.getName())
                .days(queryDays)
                .assignedCount(assignedCount)
                .directPromptCount(directPromptCount)
                .skillBoxCount(skillBoxCount)
                .loadRequestedCount(loadRequestedCount)
                .loadSucceededCount(loadSucceededCount)
                .referencedCount(referencedCount)
                .loadRate(Math.round(loadRate * 1000) / 1000.0)
                .referenceRate(Math.round(referenceRate * 1000) / 1000.0)
                .roleStats(roleStats)
                .missingReasonStats(reasonStats)
                .recentAudits(recentAudits)
                .build();
    }

    /**
     * 查找同一系统 Skill 与用户安装副本的关联技能 ID。
     * 场景：用户安装了系统技能副本 (id=10, graham_value_investing_my)，
     *       但策略实际绑定的系统预置技能 (id=1, graham_value_investing)，
     *       审计和快照记录的 skill_id 都是系统预置的。
     */
    private List<Long> findRelatedSkillIds(SkillEntity skill, Long userId) {
        Set<Long> ids = new LinkedHashSet<>();
        ids.add(skill.getId());

        String name = skill.getName();
        String baseName = name.endsWith("_my") ? name.substring(0, name.length() - 3) : name;
        Long sourceSkillId = skill.getSourceSkillId() != null
                ? skill.getSourceSkillId()
                : skill.getId();
        List<SkillEntity> relatedSkills = list(new LambdaQueryWrapper<SkillEntity>()
                .eq(SkillEntity::getIsActive, true)
                .and(scope -> scope.isNull(SkillEntity::getUserId)
                        .or()
                        .eq(SkillEntity::getUserId, userId))
                .and(related -> related.eq(SkillEntity::getId, sourceSkillId)
                        .or()
                        .eq(SkillEntity::getSourceSkillId, sourceSkillId)
                        .or()
                        .in(SkillEntity::getName, List.of(baseName, baseName + "_my"))));
        for (SkillEntity related : relatedSkills) {
            if (related.getUserId() == null || Objects.equals(related.getUserId(), userId)) {
                ids.add(related.getId());
            }
        }

        log.debug("findRelatedSkillIds skillId={} name={} result={}", skill.getId(), name, ids);
        return new ArrayList<>(ids);
    }

    private int toInt(Object value) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(value.toString());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

}
