package com.agentinvest.news;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 资讯搜索路由服务。
 *
 * <p>Agent 仍调用稳定的 search_stock_news 工具；实际数据源在服务层按策略选择。
 * 默认使用 Bocha。策略可显式指定三个搜索源之一，AUTO 依次检查 Tavily 和 Bocha 的凭据。</p>
 */
@Slf4j
@Service
public class NewsSearchService {

    public static final String PROVIDER_BOCHA = "BOCHA";
    public static final String PROVIDER_TAVILY = "TAVILY";
    public static final String PROVIDER_AUTO = "AUTO";
    public static final String PROVIDER_DEEPSEEK = "DEEPSEEK";
    public static final Set<String> PROVIDER_SELECTIONS =
            Set.of(PROVIDER_BOCHA, PROVIDER_TAVILY, PROVIDER_DEEPSEEK, PROVIDER_AUTO);

    private static final String CACHE_KEY_PREFIX = "news:search:";

    private final NewsSearchConfig config;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Map<String, NewsSearchProvider> providers;

    public NewsSearchService(NewsSearchConfig config,
                             StringRedisTemplate redisTemplate,
                             ObjectMapper objectMapper,
                             List<NewsSearchProvider> providers) {
        this.config = config;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.providers = providers.stream()
                .collect(Collectors.toUnmodifiableMap(
                        p -> normalizeProvider(p.providerId()),
                        Function.identity()));
    }

    public List<NewsSearchResult> search(String query, String freshness, int limit) {
        return search(query, freshness, limit, null);
    }

    public List<NewsSearchResult> search(String query, String freshness, int limit, String providerOverride) {
        int safeLimit = (limit <= 0 || limit > config.getMaxLimit()) ? config.getDefaultLimit() : limit;
        String safeFreshness = (freshness != null && !freshness.isBlank()) ? freshness : "noLimit";
        NewsSearchProvider provider = resolveProvider(providerOverride);

        String queryHash = sha256(query);
        String queryId = queryHash.substring(0, Math.min(12, queryHash.length()));
        String cacheKey = CACHE_KEY_PREFIX + provider.providerId().toLowerCase(Locale.ROOT)
                + ":" + safeFreshness + ":" + safeLimit + ":" + queryHash;
        String cached = null;
        try {
            cached = redisTemplate.opsForValue().get(cacheKey);
        } catch (RuntimeException e) {
            log.warn("news_search_cache_read_failed provider={} queryId={} errorType={}",
                    provider.providerId(), queryId, e.getClass().getSimpleName());
        }
        if (cached != null) {
            try {
                List<NewsSearchResult> results = objectMapper.readValue(cached,
                        objectMapper.getTypeFactory().constructCollectionType(List.class, NewsSearchResult.class));
                log.debug("news_search_cache_hit provider={} queryId={} count={}",
                        provider.providerId(), queryId, results.size());
                return results;
            } catch (JsonProcessingException e) {
                log.warn("news_search_cache_parse_failed provider={} queryId={}",
                        provider.providerId(), queryId);
            }
        }

        List<NewsSearchResult> results = provider.search(query, safeFreshness, safeLimit);
        if (!results.isEmpty()) {
            try {
                String json = objectMapper.writeValueAsString(results);
                redisTemplate.opsForValue().set(
                        cacheKey, json, Expiration.from(config.getCacheTtl()));
            } catch (JsonProcessingException | RuntimeException e) {
                log.warn("news_search_cache_write_failed provider={} queryId={} errorType={}",
                        provider.providerId(), queryId, e.getClass().getSimpleName());
            }
        }
        return results;
    }

    // 管理页测试必须验证当前凭据。它不读取、填充或刷新正常搜索的 Redis 缓存。
    List<NewsSearchResult> probeProvider(String providerId) {
        NewsSearchProvider provider = resolveProvider(providerId);
        return provider.search("贵州茅台 最新消息", "oneWeek", Math.min(3, config.getMaxLimit()));
    }

    private NewsSearchProvider resolveProvider(String providerOverride) {
        if (!config.isEnabled()) {
            throw new IllegalStateException("资讯搜索功能未启用，请检查 app.news-search.enabled 配置");
        }
        String requested = normalizeProvider(providerOverride);
        if (requested == null) {
            requested = normalizeProvider(config.getDefaultProvider());
        }
        if (requested == null) {
            requested = PROVIDER_BOCHA;
        }
        if (PROVIDER_AUTO.equals(requested)) {
            return autoProvider();
        }

        NewsSearchProvider provider = providers.get(requested);
        if (provider == null) {
            throw new IllegalStateException("不支持的资讯搜索 Provider: " + requested);
        }
        if (!provider.isConfigured()) {
            throw new IllegalStateException(requested + " 搜索 Provider 未配置 API Key");
        }
        return provider;
    }

    private NewsSearchProvider autoProvider() {
        NewsSearchProvider tavily = providers.get(PROVIDER_TAVILY);
        if (tavily != null && tavily.isConfigured()) {
            return tavily;
        }
        NewsSearchProvider bocha = providers.get(PROVIDER_BOCHA);
        if (bocha != null && bocha.isConfigured()) {
            return bocha;
        }
        throw new IllegalStateException("AUTO 需要配置 Tavily 或 Bocha 的 API Key；使用 DeepSeek Search 请显式选择");
    }

    private String normalizeProvider(String provider) {
        if (provider == null || provider.isBlank()) {
            return null;
        }
        return provider.trim().toUpperCase(Locale.ROOT);
    }

    private String sha256(String text) {
        try {
            var md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((text == null ? "" : text).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            return String.valueOf((text == null ? "" : text).hashCode());
        }
    }
}
