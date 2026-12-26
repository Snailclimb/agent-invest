package com.agentinvest.news.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("news_search_config")
public class NewsSearchConfigEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String configKey;

    private Boolean enabled;

    private String defaultProvider;

    private String bochaApiKeyEncrypted;

    private String bochaBaseUrl;

    private String tavilyApiKeyEncrypted;

    private String deepseekApiKeyEncrypted;

    private String tavilyBaseUrl;

    private String tavilySearchDepth;

    private Integer defaultLimit;

    private Integer maxLimit;

    private Integer requestTimeoutSeconds;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
