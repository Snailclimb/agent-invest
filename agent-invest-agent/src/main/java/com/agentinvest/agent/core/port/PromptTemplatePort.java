package com.agentinvest.agent.core.port;

import com.agentinvest.agent.core.model.PromptTemplate;
import java.util.List;

public interface PromptTemplatePort {

    PromptTemplate getActiveTemplate(String agentRole);

    List<PromptTemplate> listTemplates(String agentRole);

    PromptTemplate findLatestVersion(String agentRole);

    PromptTemplate findByRoleAndVersion(String agentRole, Integer version);

    long countByRole(String agentRole);

    PromptTemplate save(PromptTemplate template);

    void seedIfAbsent(PromptTemplate template);

    void deactivateByRole(String agentRole);

    void activateByRoleAndVersion(String agentRole, Integer version);

    void deleteByRoleAndVersion(String agentRole, int version);

    void updateName(String agentRole, int version, String newName);
}
