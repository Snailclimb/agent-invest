package com.agentinvest.agent.infrastructure.persistence.mapper;

import com.agentinvest.agent.infrastructure.persistence.entity.PromptTemplateEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

public interface PromptTemplateMapper extends BaseMapper<PromptTemplateEntity> {
    @org.apache.ibatis.annotations.Insert("""
            INSERT INTO prompt_template (agent_role, version, name, content, is_active)
            SELECT #{agentRole}, 1, #{name}, #{content}, true
            WHERE NOT EXISTS (SELECT 1 FROM prompt_template WHERE agent_role = #{agentRole})
            ON CONFLICT DO NOTHING
            """)
    int seedIfAbsent(PromptTemplateEntity template);
}
