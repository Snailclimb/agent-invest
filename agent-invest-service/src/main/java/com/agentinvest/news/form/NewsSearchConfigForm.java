package com.agentinvest.news.form;

import lombok.Data;

@Data
public class NewsSearchConfigForm {

    private Boolean enabled;

    private String defaultProvider;

    private String bochaApiKey;

    private String bochaBaseUrl;

    private String tavilyApiKey;

    private String deepseekApiKey;

    private String tavilyBaseUrl;

    private String tavilySearchDepth;

    private Integer defaultLimit;

    private Integer maxLimit;

    private Integer requestTimeoutSeconds;
}
