package com.agentinvest.news.vo;

import lombok.Data;

@Data
public class NewsSearchConfigVO {

    private Boolean enabled;

    private String defaultProvider;

    private Boolean bochaApiKeyConfigured;

    private String bochaBaseUrl;

    private Boolean tavilyApiKeyConfigured;

    private Boolean deepseekApiKeyConfigured;

    private String tavilyBaseUrl;

    private String tavilySearchDepth;

    private Integer defaultLimit;

    private Integer maxLimit;

    private Integer requestTimeoutSeconds;
}
