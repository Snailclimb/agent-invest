package com.agentinvest.skill.mapper;

import com.agentinvest.skill.entity.StrategySkillEntity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface StrategySkillMapper {

    @Select("SELECT skill_id FROM strategy_skill WHERE strategy_id = #{strategyId} ORDER BY priority")
    List<Long> selectSkillIdsByStrategyId(Long strategyId);

    @Select("SELECT COUNT(*) FROM strategy_skill WHERE skill_id = #{skillId}")
    long countBySkillId(Long skillId);

    @Delete("DELETE FROM strategy_skill WHERE strategy_id = #{strategyId}")
    int deleteByStrategyId(Long strategyId);

    @Insert("""
            INSERT INTO strategy_skill (strategy_id, skill_id, priority)
            VALUES (#{strategyId}, #{skillId}, #{priority})
            """)
    int insert(StrategySkillEntity entity);
}
