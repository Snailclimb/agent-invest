package com.agentinvest.controller;

import com.agentinvest.common.result.Result;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.skill.SkillDomainService;
import com.agentinvest.skill.SkillDomainService.SkillListItem;
import com.agentinvest.skill.SkillTemplate;
import com.agentinvest.skill.entity.SkillHistoryEntity;
import com.agentinvest.skill.entity.SkillEntity;
import com.agentinvest.skill.vo.SkillUsageStatsVO;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 知识技能控制器
 */
@RestController
@RequestMapping("/api/skill")
@RequiredArgsConstructor
public class SkillController {

    private final SkillDomainService skillService;

    /**
     * 获取可用技能列表（当前用户 + 系统预置）
     */
    @GetMapping("/list")
    public Result<List<SkillVO>> list() {
        Long userId = StpUtils.getUserId();
        return Result.success(skillService.listVisibleSkills(userId).stream()
                .map(this::toVO)
                .toList());
    }

    /**
     * 获取系统预置技能列表
     */
    @GetMapping("/system/list")
    public Result<List<SkillVO>> systemList() {
        Long userId = StpUtils.getUserId();
        return Result.success(skillService.listVisibleSkills(userId).stream()
                .filter(SkillListItem::system)
                .map(this::toVO)
                .toList());
    }

    /**
     * 获取技能详情
     */
    @GetMapping("/detail")
    public Result<SkillDetailVO> detail(@RequestParam Long id) {
        Long userId = StpUtils.getUserId();
        SkillEntity skill = skillService.getVisibleSkillById(id, userId);
        if (skill == null) {
            return Result.error(404, "技能不存在");
        }
        return Result.success(toDetailVO(skill));
    }

    /**
     * 创建技能
     */
    @PostMapping("/save")
    public Result<SkillVO> save(@RequestBody @Valid SkillSaveForm form) {
        Long userId = StpUtils.getUserId();
        SkillEntity entity = SkillEntity.builder()
                .userId(userId)
                .name(form.getName())
                .description(form.getDescription())
                .skillContent(form.getSkillContent())
                .tags(form.getTags())
                .applicableRoles(form.getApplicableRoles())
                .build();

        if (form.getId() != null) {
            // 更新
            SkillEntity updated = skillService.updateSkill(form.getId(), userId, entity);
            return Result.success(toVO(updated));
        } else {
            // 创建
            SkillEntity created = skillService.createSkill(entity);
            return Result.success(toVO(created));
        }
    }

    /**
     * 删除技能
     */
    @PostMapping("/delete")
    public Result<Void> delete(@RequestParam Long id) {
        Long userId = StpUtils.getUserId();
        skillService.deleteSkill(id, userId);
        return Result.success(null);
    }

    /**
     * 获取策略已绑定的技能ID列表
     */
    @GetMapping("/strategy/list")
    public Result<List<Long>> strategySkillList(@RequestParam Long strategyId) {
        List<Long> skillIds = skillService.getSkillIdsByStrategyId(strategyId);
        // 将系统技能 ID 映射为用户安装副本 ID，确保前端下拉框能正确回显
        Long userId = StpUtils.getUserId();
        List<Long> mappedIds = skillService.mapToUserSkillIds(skillIds, userId);
        return Result.success(mappedIds);
    }

    /**
     * 绑定技能到策略（全量替换）
     */
    @PostMapping("/strategy/bind")
    public Result<Void> bindStrategy(@RequestBody @Valid StrategyBindForm form) {
        skillService.bindSkillsToStrategy(form.getStrategyId(), form.getSkillIds());
        return Result.success(null);
    }

    // ==================== 模板 ====================

    /**
     * 获取标准 Skill 编写模板
     */
    @GetMapping("/template")
    public Result<SkillTemplateVO> getTemplate() {
        SkillTemplateVO vo = new SkillTemplateVO();
        vo.setTemplate(SkillTemplate.FULL_TEMPLATE);
        vo.setRequiredSections(SkillTemplate.REQUIRED_SECTIONS);
        return Result.success(vo);
    }

    /**
     * 校验 Skill 内容格式
     */
    @PostMapping("/validate-template")
    public Result<SkillTemplateCheckVO> validateTemplate(@RequestBody String content) {
        if (content == null || content.isBlank()) {
            SkillTemplateCheckVO vo = new SkillTemplateCheckVO();
            vo.setAllSectionsPresent(false);
            vo.setMissingSections(SkillTemplate.REQUIRED_SECTIONS);
            vo.setSuggestions(List.of("请先输入技能内容"));
            return Result.success(vo);
        }
        SkillTemplate.SkillTemplateCheckResult result = SkillTemplate.check(content);
        SkillTemplateCheckVO vo = new SkillTemplateCheckVO();
        vo.setAllSectionsPresent(result.isAllSectionsPresent());
        vo.setMissingSections(result.getMissingSections());
        vo.setSuggestions(result.getSuggestions());
        return Result.success(vo);
    }

    // ==================== VO / Form ====================

    /**
     * 安装系统预置技能（克隆到用户技能库）
     */
    @PostMapping("/system/install")
    public Result<SkillVO> installSystemSkill(@RequestParam Long id) {
        Long userId = StpUtils.getUserId();
        SkillEntity installed = skillService.installSystemSkill(id, userId);
        return Result.success(toVO(installed));
    }

    // ==================== 使用效果统计 ====================

    /**
     * 获取技能使用效果统计
     */
    @GetMapping("/usage-stats")
    public Result<SkillUsageStatsVO> usageStats(
            @RequestParam Long id,
            @RequestParam(defaultValue = "30") Integer days) {
        Long userId = StpUtils.getUserId();
        SkillUsageStatsVO stats = skillService.getSkillUsageStats(id, userId, days);
        return Result.success(stats);
    }

    // ==================== 版本历史 ====================

    /**
     * 获取技能版本历史列表（不含 skillContent，轻量）
     */
    @GetMapping("/history")
    public Result<List<SkillHistoryVO>> history(@RequestParam Long id) {
        Long userId = StpUtils.getUserId();
        SkillEntity current = skillService.getVisibleSkillById(id, userId);
        if (current == null) {
            return Result.error(404, "技能不存在");
        }
        List<SkillHistoryEntity> historyList = skillService.getSkillHistory(id, userId);
        List<SkillHistoryVO> vos = historyList.stream()
                .map(this::toHistoryVO).collect(Collectors.toList());
        // 在最前面追加当前版本
        vos.add(0, SkillHistoryVO.builder()
                .skillId(current.getId())
                .version(current.getVersion())
                .description(current.getDescription())
                .isCurrent(true)
                .createdAt(current.getUpdatedAt())
                .build());
        return Result.success(vos);
    }

    /**
     * 获取某个历史版本的完整内容
     */
    @GetMapping("/history/detail")
    public Result<SkillHistoryDetailVO> historyDetail(
            @RequestParam Long id, @RequestParam Integer version) {
        Long userId = StpUtils.getUserId();
        SkillEntity current = skillService.getVisibleSkillById(id, userId);
        if (current == null) {
            return Result.error(404, "技能不存在");
        }
        // 当前版本直接从主表返回
        if (version.equals(current.getVersion())) {
            return Result.success(SkillHistoryDetailVO.builder()
                    .skillId(current.getId())
                    .version(current.getVersion())
                    .description(current.getDescription())
                    .skillContent(current.getSkillContent())
                    .summaryText(current.getSummaryText())
                    .isCurrent(true)
                    .createdAt(current.getUpdatedAt())
                    .build());
        }
        SkillHistoryEntity history = skillService.getSkillHistoryVersion(id, version, userId);
        if (history == null) {
            return Result.error(404, "版本不存在");
        }
        return Result.success(toHistoryDetailVO(history));
    }

    /**
     * 回滚到指定版本（当前版本归档，旧内容作为新版本）
     */
    @PostMapping("/history/rollback")
    public Result<SkillVO> rollback(@RequestParam Long id, @RequestParam Integer version) {
        Long userId = StpUtils.getUserId();
        SkillEntity updated = skillService.rollbackSkill(id, version, userId);
        return Result.success(toVO(updated));
    }

    private SkillVO toVO(SkillEntity entity) {
        // 非列表接口不标注 installed
        return toVO(SkillListItem.from(entity, false));
    }

    private SkillVO toVO(SkillListItem item) {
        SkillVO vo = new SkillVO();
        vo.setId(item.id());
        vo.setName(item.name());
        vo.setDescription(item.description());
        vo.setTags(item.tags());
        vo.setSystem(item.system());
        vo.setInstalled(item.installed());
        vo.setVersion(item.version());
        vo.setUpdatedAt(item.updatedAt());
        vo.setApplicableRoles(item.applicableRoles());
        return vo;
    }

    private SkillDetailVO toDetailVO(SkillEntity entity) {
        SkillDetailVO vo = new SkillDetailVO();
        vo.setId(entity.getId());
        vo.setName(entity.getName());
        vo.setDescription(entity.getDescription());
        vo.setSkillContent(entity.getSkillContent());
        vo.setSummaryText(entity.getSummaryText());
        vo.setTags(entity.getTags());
        vo.setSystem(entity.getUserId() == null);
        vo.setVersion(entity.getVersion());
        vo.setUpdatedAt(entity.getUpdatedAt());
        vo.setApplicableRoles(entity.getApplicableRoles());
        return vo;
    }

    private SkillHistoryVO toHistoryVO(SkillHistoryEntity entity) {
        return SkillHistoryVO.builder()
                .skillId(entity.getSkillId())
                .version(entity.getVersion())
                .description(entity.getDescription())
                .isCurrent(false)
                .createdAt(entity.getCreatedAt())
                .build();
    }

    private SkillHistoryDetailVO toHistoryDetailVO(SkillHistoryEntity entity) {
        return SkillHistoryDetailVO.builder()
                .skillId(entity.getSkillId())
                .version(entity.getVersion())
                .description(entity.getDescription())
                .skillContent(entity.getSkillContent())
                .summaryText(entity.getSummaryText())
                .isCurrent(false)
                .createdAt(entity.getCreatedAt())
                .build();
    }

    @Data
    public static class SkillSaveForm {
        private Long id;
        @NotBlank(message = "技能名称不能为空")
        private String name;
        @NotBlank(message = "技能描述不能为空")
        private String description;
        @NotBlank(message = "技能内容不能为空")
        private String skillContent;
        private List<String> tags;
        private List<String> applicableRoles;
    }

    @Data
    public static class StrategyBindForm {
        @NotNull(message = "策略ID不能为空")
        private Long strategyId;
        private List<Long> skillIds;
    }

    @Data
    public static class SkillVO {
        private Long id;
        private String name;
        private String description;
        private List<String> tags;
        private boolean system;
        private boolean installed;  // 用户是否已安装（仅对 system=true 有意义）
        private boolean installable; // 是否可安装（仅对 system=true 且未安装时有意义）
        private Integer version;
        private java.time.LocalDateTime updatedAt;
        private List<String> applicableRoles;
    }

    @Data
    public static class SkillDetailVO {
        private Long id;
        private String name;
        private String description;
        private String skillContent;
        private String summaryText;
        private List<String> tags;
        private boolean system;
        private Integer version;
        private java.time.LocalDateTime updatedAt;
        private List<String> applicableRoles;
    }

    @Data
    public static class SkillTemplateVO {
        private String template;
        private List<String> requiredSections;
    }

    @Data
    public static class SkillTemplateCheckVO {
        private boolean allSectionsPresent;
        private List<String> missingSections;
        private List<String> suggestions;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SkillHistoryVO {
        private Long skillId;
        private Integer version;
        private String description;
        @JsonProperty("isCurrent")
        private boolean isCurrent;
        private java.time.LocalDateTime createdAt;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SkillHistoryDetailVO {
        private Long skillId;
        private Integer version;
        private String description;
        private String skillContent;
        private String summaryText;
        @JsonProperty("isCurrent")
        private boolean isCurrent;
        private java.time.LocalDateTime createdAt;
    }
}
