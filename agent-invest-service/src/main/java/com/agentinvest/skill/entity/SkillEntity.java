package com.agentinvest.skill.entity;

import com.agentinvest.analysis.mybatis.JsonbTypeHandler;
import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "knowledge_skill", autoResultMap = true)
public class SkillEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long sourceSkillId;

    private String name;

    private String description;

    private String skillContent;

    private String summaryText;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private List<String> tags;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, Object> sourceRefs;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private List<String> applicableRoles;

    private Integer version;

    private Boolean isActive;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
