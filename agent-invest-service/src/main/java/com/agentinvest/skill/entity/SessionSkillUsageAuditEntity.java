package com.agentinvest.skill.entity;

import com.agentinvest.analysis.mybatis.JsonbTypeHandler;
import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "session_skill_usage_audit", autoResultMap = true)
public class SessionSkillUsageAuditEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String sessionId;

    private String roleCode;

    private Long skillId;

    private String skillName;

    private Integer skillVersion;

    private String agentSkillId;

    private String source;

    private Integer priority;

    private String injectionMode;

    private Boolean registered;

    private Boolean loadRequested;

    private Boolean loadSucceeded;

    private String loadToolCallId;

    private String loadPath;

    private Boolean referencedInOutput;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private List<String> appliedSteps;

    private String missingReason;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
