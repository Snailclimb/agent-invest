package com.agentinvest.agent.infrastructure.persistence.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * memory_config 表实体
 */
@Data
@TableName("memory_config")
public class MemoryConfigEntity {

    @TableId(type = IdType.INPUT)
    private Long userId;

    /**
     * 是否启用记忆系统
     * 注: 使用 Boolean 包装类型 + @JsonProperty 确保 JSON 序列化一致性
     */
    @JsonProperty("enabled")
    private Boolean enabled;

    private String summaryModel;

    private Integer recentRoundsKeep;

    private Integer compressionThreshold;

    private Integer maxKeyFacts;

    private Integer summaryMaxLength;

    private LocalDateTime updatedAt;
}
