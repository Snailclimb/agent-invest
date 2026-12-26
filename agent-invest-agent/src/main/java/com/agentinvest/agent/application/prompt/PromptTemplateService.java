package com.agentinvest.agent.application.prompt;

import com.agentinvest.agent.core.model.PromptTemplate;
import com.agentinvest.agent.core.port.PromptTemplatePort;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 提示词模板应用服务（版本管理）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PromptTemplateService {

    private final PromptTemplatePort promptTemplatePort;

    public PromptTemplate getActiveTemplate(String agentRole) {
        return promptTemplatePort.getActiveTemplate(agentRole);
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public java.util.Map<String, PromptTemplate> freezeTemplates(java.util.Set<String> keys) {
        java.util.Map<String, PromptTemplate> selected = new java.util.LinkedHashMap<>();
        keys.stream().sorted().forEach(key -> selected.put(key, promptTemplatePort.getActiveTemplate(key)));
        return selected;
    }

    public List<PromptTemplate> listTemplates(String agentRole) {
        return promptTemplatePort.listTemplates(agentRole);
    }

    @Transactional(rollbackFor = Exception.class)
    public PromptTemplate createNewVersion(
            String agentRole,
            String name,
            String content,
            String description,
            Boolean activateNow
    ) {
        PromptPlaceholderValidator.validate(agentRole, content);
        PromptTemplate latest = promptTemplatePort.findLatestVersion(agentRole);
        Integer maxVersion = latest != null ? latest.version() : null;
        int nextVersion = (maxVersion == null ? 0 : maxVersion) + 1;

        PromptTemplate template = new PromptTemplate(
                null,
                agentRole,
                nextVersion,
                name,
                content,
                null,
                Boolean.TRUE.equals(activateNow),
                description,
                null
        );
        PromptTemplate saved = promptTemplatePort.save(template);

        if (Boolean.TRUE.equals(activateNow)) {
            activateVersion(agentRole, nextVersion);
        }
        return saved;
    }

    /**
     * 幂等初始化：若该 agentRole 尚无任何版本，则写入 version=1 的默认模板并激活。
     * 已存在则跳过，不覆盖用户的修改。
     */
    @Transactional(rollbackFor = Exception.class)
    public void initIfAbsent(String agentRole, String name, String content) {
        PromptPlaceholderValidator.validate(agentRole, content);
        boolean exists = promptTemplatePort.countByRole(agentRole) > 0;
        if (!exists) {
            PromptTemplate template = new PromptTemplate(
                    null,
                    agentRole,
                    1,
                    name,
                    content,
                    null,
                    true,
                    null,
                    null
            );
            promptTemplatePort.seedIfAbsent(template);
            log.info("prompt_template_seeded agentRole={}", agentRole);
        }
    }

    /**
     * 幂等初始化或自动升级：
     * - 若该 agentRole 尚无版本，写入 version=1 并激活
     * - 若已存在但内容与当前激活版本不同，创建新版本并激活（保留历史版本）
     */
    @Transactional(rollbackFor = Exception.class)
    public void initOrUpgrade(String agentRole, String name, String content) {
        PromptPlaceholderValidator.validate(agentRole, content);
        PromptTemplate active = promptTemplatePort.getActiveTemplate(agentRole);
        if (active == null) {
            PromptTemplate template = new PromptTemplate(
                    null,
                    agentRole,
                    1,
                    name,
                    content,
                    null,
                    true,
                    null,
                    null
            );
            promptTemplatePort.save(template);
            log.info("prompt_template_seeded agentRole={}", agentRole);
        } else {
            String existingContent = active.content() != null ? active.content().strip() : "";
            if (!content.strip().equals(existingContent)) {
                createNewVersion(agentRole, name, content, "系统升级默认模板", true);
                log.info("prompt_template_upgraded agentRole={}", agentRole);
            }
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void activateVersion(String agentRole, Integer version) {
        PromptTemplate target = promptTemplatePort.findByRoleAndVersion(agentRole, version);
        if (target == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "模板版本不存在");
        }

        PromptPlaceholderValidator.validate(agentRole, target.content());

        promptTemplatePort.deactivateByRole(agentRole);
        promptTemplatePort.activateByRoleAndVersion(agentRole, version);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteTemplate(String agentRole, int version) {
        PromptTemplate target = promptTemplatePort.findByRoleAndVersion(agentRole, version);
        if (target == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "模板版本不存在");
        }
        if (Boolean.TRUE.equals(target.active())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不能删除当前生效版本");
        }
        promptTemplatePort.deleteByRoleAndVersion(agentRole, version);
        log.info("prompt_template_deleted agentRole={} version={}", agentRole, version);
    }

    @Transactional(rollbackFor = Exception.class)
    public void renameTemplate(String agentRole, int version, String name) {
        if (name == null || name.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "名称不能为空");
        }
        PromptTemplate target = promptTemplatePort.findByRoleAndVersion(agentRole, version);
        if (target == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "模板版本不存在");
        }
        promptTemplatePort.updateName(agentRole, version, name.trim());
        log.info("prompt_template_renamed agentRole={} version={} name={}", agentRole, version, name.trim());
    }
}
