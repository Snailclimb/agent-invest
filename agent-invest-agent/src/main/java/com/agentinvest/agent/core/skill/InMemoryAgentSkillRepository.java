package com.agentinvest.agent.core.skill;

import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.AgentSkillRepository;
import io.agentscope.core.skill.repository.AgentSkillRepositoryInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-analysis AgentScope skill repository backed by strategy-selected skills.
 */
public class InMemoryAgentSkillRepository implements AgentSkillRepository {

    private final Map<String, AgentSkill> skillsById = new LinkedHashMap<>();
    private final Map<String, AgentSkill> skillsByName = new LinkedHashMap<>();
    private boolean writable;

    public InMemoryAgentSkillRepository(List<AgentSkill> skills) {
        if (skills == null) {
            return;
        }
        for (AgentSkill skill : skills) {
            if (skill == null) {
                continue;
            }
            skillsById.put(skill.getSkillId(), skill);
            skillsByName.put(skill.getName(), skill);
        }
    }

    @Override
    public AgentSkill getSkill(String name) {
        AgentSkill byId = skillsById.get(name);
        return byId != null ? byId : skillsByName.get(name);
    }

    @Override
    public List<String> getAllSkillNames() {
        return new ArrayList<>(skillsByName.keySet());
    }

    @Override
    public List<AgentSkill> getAllSkills() {
        return new ArrayList<>(skillsById.values());
    }

    @Override
    public boolean save(List<AgentSkill> skills, boolean overwrite) {
        if (!writable || skills == null) {
            return false;
        }
        for (AgentSkill skill : skills) {
            if (skill == null || (!overwrite && skillExists(skill.getSkillId()))) {
                continue;
            }
            skillsById.put(skill.getSkillId(), skill);
            skillsByName.put(skill.getName(), skill);
        }
        return true;
    }

    @Override
    public boolean delete(String name) {
        if (!writable) {
            return false;
        }
        AgentSkill removed = skillsById.remove(name);
        if (removed == null) {
            removed = skillsByName.remove(name);
        }
        if (removed != null) {
            skillsById.remove(removed.getSkillId());
            skillsByName.remove(removed.getName());
            return true;
        }
        return false;
    }

    @Override
    public boolean skillExists(String name) {
        return skillsById.containsKey(name) || skillsByName.containsKey(name);
    }

    @Override
    public AgentSkillRepositoryInfo getRepositoryInfo() {
        return new AgentSkillRepositoryInfo("memory", "analysis-context", writable);
    }

    @Override
    public String getSource() {
        return "analysis-context";
    }

    @Override
    public void setWriteable(boolean writable) {
        this.writable = writable;
    }

    @Override
    public boolean isWriteable() {
        return writable;
    }
}
