package com.agentinvest.skill.mapper;

import com.agentinvest.skill.entity.SessionSkillUsageAuditEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public interface SessionSkillUsageAuditMapper extends BaseMapper<SessionSkillUsageAuditEntity> {

    List<Map<String, Object>> selectOverallStats(@Param("skillIds") List<Long> skillIds,
                                                  @Param("userId") Long userId,
                                                  @Param("startTime") LocalDateTime startTime);

    List<Map<String, Object>> selectRoleStats(@Param("skillIds") List<Long> skillIds,
                                               @Param("userId") Long userId,
                                               @Param("startTime") LocalDateTime startTime);

    List<Map<String, Object>> selectMissingReasonStats(@Param("skillIds") List<Long> skillIds,
                                                        @Param("userId") Long userId,
                                                        @Param("startTime") LocalDateTime startTime);

    List<Map<String, Object>> selectRecentAudits(@Param("skillIds") List<Long> skillIds,
                                                  @Param("userId") Long userId,
                                                  @Param("startTime") LocalDateTime startTime);

    /**
     * 从 session_skill_snapshot 统计分配次数（覆盖审计功能上线前的会话）
     */
    int selectSnapshotAssignedCount(@Param("skillIds") List<Long> skillIds,
                                    @Param("userId") Long userId,
                                    @Param("startTime") LocalDateTime startTime);
}
