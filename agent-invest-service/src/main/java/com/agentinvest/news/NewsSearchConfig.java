package com.agentinvest.news;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 资讯搜索配置。
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "app.news-search")
public class NewsSearchConfig {

    /**
     * 资讯搜索开关。
     */
    private volatile boolean enabled = true;

    /**
     * 博查 API Key。
     */
    private volatile String apiKey;

    /**
     * 博查 API 端点。
     */
    private volatile String baseUrl = "https://api.bocha.cn";

    /**
     * 默认搜索 Provider：BOCHA / TAVILY / DEEPSEEK / AUTO。
     */
    private volatile String defaultProvider = "BOCHA";

    /**
     * Tavily API Key。
     */
    private volatile String tavilyApiKey;

    /** 独立 Search API 的凭据。 */
    private volatile String deepseekApiKey;

    /**
     * Tavily API 端点。
     */
    private volatile String tavilyBaseUrl = "https://api.tavily.com";

    /**
     * Tavily 搜索深度：basic / advanced / fast / ultra-fast。
     */
    private volatile String tavilySearchDepth = "basic";

    /**
     * 搜索结果缓存 TTL。
     */
    private Duration cacheTtl = Duration.ofMinutes(30);

    /**
     * 默认返回条数。
     */
    private volatile int defaultLimit = 10;

    /**
     * 最大返回条数。
     */
    private volatile int maxLimit = 20;

    /**
     * HTTP 请求超时时间，单位秒。
     */
    private volatile int requestTimeoutSeconds = 15;
}
