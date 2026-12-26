package com.agentinvest.skill.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("session_skill_snapshot")
public class SessionSkillSnapshotEntity {

    @TableId(type = IdType.INPUT)
    private String sessionId;

    private Long skillId;

    private String skillName;

    private Integer skillVersion;
}
