package com.agentinvest.agent.infrastructure.persistence;

import com.agentinvest.agent.core.model.PromptTemplate;
import com.agentinvest.agent.core.port.PromptTemplatePort;
import com.agentinvest.agent.infrastructure.persistence.entity.PromptTemplateEntity;
import com.agentinvest.agent.infrastructure.persistence.mapper.PromptTemplateMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class PromptTemplateRepositoryAdapter implements PromptTemplatePort {

    private final PromptTemplateMapper promptTemplateMapper;

    @Override
    public PromptTemplate getActiveTemplate(String agentRole) {
        return toModel(promptTemplateMapper.selectOne(new LambdaQueryWrapper<PromptTemplateEntity>()
                .eq(PromptTemplateEntity::getAgentRole, agentRole)
                .eq(PromptTemplateEntity::getIsActive, true)
                .orderByDesc(PromptTemplateEntity::getVersion)
                .last("LIMIT 1")));
    }

    @Override
    public List<PromptTemplate> listTemplates(String agentRole) {
        LambdaQueryWrapper<PromptTemplateEntity> wrapper = new LambdaQueryWrapper<PromptTemplateEntity>()
                .orderByDesc(PromptTemplateEntity::getCreatedAt);
        if (agentRole != null && !agentRole.isBlank()) {
            wrapper.eq(PromptTemplateEntity::getAgentRole, agentRole);
        }
        return promptTemplateMapper.selectList(wrapper).stream().map(this::toModel).toList();
    }

    @Override
    public PromptTemplate findLatestVersion(String agentRole) {
        return toModel(promptTemplateMapper.selectOne(new LambdaQueryWrapper<PromptTemplateEntity>()
                .select(PromptTemplateEntity::getVersion)
                .eq(PromptTemplateEntity::getAgentRole, agentRole)
                .orderByDesc(PromptTemplateEntity::getVersion)
                .last("LIMIT 1")));
    }

    @Override
    public PromptTemplate findByRoleAndVersion(String agentRole, Integer version) {
        return toModel(promptTemplateMapper.selectOne(new LambdaQueryWrapper<PromptTemplateEntity>()
                .eq(PromptTemplateEntity::getAgentRole, agentRole)
                .eq(PromptTemplateEntity::getVersion, version)
                .last("LIMIT 1")));
    }

    @Override
    public long countByRole(String agentRole) {
        return promptTemplateMapper.selectCount(new LambdaQueryWrapper<PromptTemplateEntity>()
                .eq(PromptTemplateEntity::getAgentRole, agentRole));
    }

    @Override
    public PromptTemplate save(PromptTemplate template) {
        PromptTemplateEntity entity = toEntity(template);
        promptTemplateMapper.insert(entity);
        return toModel(entity);
    }

    @Override
    public void seedIfAbsent(PromptTemplate template) {
        promptTemplateMapper.seedIfAbsent(toEntity(template));
    }

    @Override
    public void deactivateByRole(String agentRole) {
        promptTemplateMapper.update(null, new LambdaUpdateWrapper<PromptTemplateEntity>()
                .eq(PromptTemplateEntity::getAgentRole, agentRole)
                .set(PromptTemplateEntity::getIsActive, false));
    }

    @Override
    public void activateByRoleAndVersion(String agentRole, Integer version) {
        promptTemplateMapper.update(null, new LambdaUpdateWrapper<PromptTemplateEntity>()
                .eq(PromptTemplateEntity::getAgentRole, agentRole)
                .eq(PromptTemplateEntity::getVersion, version)
                .set(PromptTemplateEntity::getIsActive, true));
    }

    @Override
    public void deleteByRoleAndVersion(String agentRole, int version) {
        promptTemplateMapper.delete(new LambdaQueryWrapper<PromptTemplateEntity>()
                .eq(PromptTemplateEntity::getAgentRole, agentRole)
                .eq(PromptTemplateEntity::getVersion, version));
    }

    @Override
    public void updateName(String agentRole, int version, String newName) {
        promptTemplateMapper.update(null, new LambdaUpdateWrapper<PromptTemplateEntity>()
                .eq(PromptTemplateEntity::getAgentRole, agentRole)
                .eq(PromptTemplateEntity::getVersion, version)
                .set(PromptTemplateEntity::getName, newName));
    }

    private PromptTemplate toModel(PromptTemplateEntity entity) {
        if (entity == null) {
            return null;
        }
        return new PromptTemplate(
                entity.getId(),
                entity.getAgentRole(),
                entity.getVersion(),
                entity.getName(),
                entity.getContent(),
                entity.getVariables(),
                entity.getIsActive(),
                entity.getDescription(),
                entity.getCreatedAt()
        );
    }

    private PromptTemplateEntity toEntity(PromptTemplate template) {
        PromptTemplateEntity entity = new PromptTemplateEntity();
        entity.setId(template.id());
        entity.setAgentRole(template.agentRole());
        entity.setVersion(template.version());
        entity.setName(template.name());
        entity.setContent(template.content());
        entity.setVariables(template.variables());
        entity.setIsActive(template.active());
        entity.setDescription(template.description());
        entity.setCreatedAt(template.createdAt());
        return entity;
    }
}
