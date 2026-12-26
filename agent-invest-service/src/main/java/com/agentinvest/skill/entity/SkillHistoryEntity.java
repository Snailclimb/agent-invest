package com.agentinvest.skill.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("knowledge_skill_history")
public class SkillHistoryEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long skillId;

    private Integer version;

    private String description;

    private String skillContent;

    private String summaryText;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
