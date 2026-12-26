package com.agentinvest.news;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.SensitiveDataEncryptor;
import com.agentinvest.news.entity.NewsSearchConfigEntity;
import com.agentinvest.news.form.NewsSearchConfigForm;
import com.agentinvest.news.mapper.NewsSearchConfigMapper;
import com.agentinvest.news.vo.NewsSearchConfigVO;
import com.agentinvest.news.vo.NewsSearchTestResultVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class NewsSearchConfigService extends ServiceImpl<NewsSearchConfigMapper, NewsSearchConfigEntity> {

    private static final String GLOBAL_CONFIG_KEY = "global";
    private static final Set<String> TAVILY_DEPTHS = Set.of("basic", "advanced", "fast", "ultra-fast");

    private final NewsSearchConfig runtimeConfig;
    private final SensitiveDataEncryptor sensitiveDataEncryptor;
    private final NewsSearchService newsSearchService;

    @PostConstruct
    public void applyStoredConfigOnStartup() {
        NewsSearchConfigEntity entity = getStoredConfig();
        if (entity != null) {
            applyToRuntime(entity);
            log.info("news_search_config_loaded provider={}", runtimeConfig.getDefaultProvider());
        }
    }

    public NewsSearchConfigVO getConfig() {
        NewsSearchConfigEntity entity = getStoredConfig();
        return toVO(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public NewsSearchConfigVO saveConfig(NewsSearchConfigForm form) {
        NewsSearchConfigEntity entity = getStoredConfig();
        if (entity == null) {
            entity = new NewsSearchConfigEntity();
            entity.setConfigKey(GLOBAL_CONFIG_KEY);
        }

        entity.setEnabled(form.getEnabled() == null ? Boolean.TRUE : form.getEnabled());
        entity.setDefaultProvider(normalizeProvider(form.getDefaultProvider()));
        entity.setBochaBaseUrl(normalizeUrl(form.getBochaBaseUrl(), "https://api.bocha.cn"));
        entity.setTavilyBaseUrl(normalizeUrl(form.getTavilyBaseUrl(), "https://api.tavily.com"));
        entity.setTavilySearchDepth(normalizeTavilyDepth(form.getTavilySearchDepth()));
        entity.setDefaultLimit(clamp(form.getDefaultLimit(), 1, 20, 10));
        entity.setMaxLimit(clamp(form.getMaxLimit(), entity.getDefaultLimit(), 20, 20));
        entity.setRequestTimeoutSeconds(clamp(form.getRequestTimeoutSeconds(), 3, 60, 15));

        if (hasText(form.getBochaApiKey())) {
            entity.setBochaApiKeyEncrypted(sensitiveDataEncryptor.encrypt(form.getBochaApiKey().trim()));
        }
        if (hasText(form.getTavilyApiKey())) {
            entity.setTavilyApiKeyEncrypted(sensitiveDataEncryptor.encrypt(form.getTavilyApiKey().trim()));
        }

        if (hasText(form.getDeepseekApiKey())) {
            entity.setDeepseekApiKeyEncrypted(sensitiveDataEncryptor.encrypt(form.getDeepseekApiKey().trim()));
        }

        saveOrUpdate(entity);
        applyToRuntime(entity);
        log.info("news_search_config_saved provider={} enabled={}", entity.getDefaultProvider(), entity.getEnabled());
        return toVO(entity);
    }

    public NewsSearchTestResultVO testProvider(String providerId) {
        String provider = normalizeProvider(providerId);
        if ("AUTO".equals(provider)) {
            return NewsSearchTestResultVO.of(false, "请选择具体的搜索服务进行连接测试", 0);
        }
        try {
            List<NewsSearchResult> results = newsSearchService.probeProvider(provider);
            return NewsSearchTestResultVO.of(true,
                    results.isEmpty() ? "连接成功，但未返回结果" : "连接成功",
                    results.size());
        } catch (RuntimeException ex) {
            log.warn("news_search_provider_test_failed provider={} errorType={}",
                    provider, ex.getClass().getSimpleName());
            return NewsSearchTestResultVO.of(
                    false, "连接测试失败，请检查配置或稍后重试", 0);
        }
    }

    private NewsSearchConfigEntity getStoredConfig() {
        return getOne(new LambdaQueryWrapper<NewsSearchConfigEntity>()
                .eq(NewsSearchConfigEntity::getConfigKey, GLOBAL_CONFIG_KEY)
                .last("LIMIT 1"));
    }

    private void applyToRuntime(NewsSearchConfigEntity entity) {
        if (hasText(entity.getDeepseekApiKeyEncrypted())) {
            runtimeConfig.setDeepseekApiKey(sensitiveDataEncryptor.decrypt(entity.getDeepseekApiKeyEncrypted()));
        }
        runtimeConfig.setEnabled(Boolean.TRUE.equals(entity.getEnabled()));
        runtimeConfig.setDefaultProvider(entity.getDefaultProvider());
        runtimeConfig.setBaseUrl(entity.getBochaBaseUrl());
        runtimeConfig.setTavilyBaseUrl(entity.getTavilyBaseUrl());
        runtimeConfig.setTavilySearchDepth(entity.getTavilySearchDepth());
        runtimeConfig.setDefaultLimit(entity.getDefaultLimit());
        runtimeConfig.setMaxLimit(entity.getMaxLimit());
        runtimeConfig.setRequestTimeoutSeconds(entity.getRequestTimeoutSeconds());
        if (hasText(entity.getBochaApiKeyEncrypted())) {
            runtimeConfig.setApiKey(sensitiveDataEncryptor.decrypt(entity.getBochaApiKeyEncrypted()));
        }
        if (hasText(entity.getTavilyApiKeyEncrypted())) {
            runtimeConfig.setTavilyApiKey(sensitiveDataEncryptor.decrypt(entity.getTavilyApiKeyEncrypted()));
        }
    }

    private NewsSearchConfigVO toVO(NewsSearchConfigEntity entity) {
        NewsSearchConfigVO vo = new NewsSearchConfigVO();
        vo.setEnabled(entity == null ? runtimeConfig.isEnabled() : entity.getEnabled());
        vo.setDefaultProvider(entity == null ? runtimeConfig.getDefaultProvider() : entity.getDefaultProvider());
        vo.setBochaBaseUrl(entity == null ? runtimeConfig.getBaseUrl() : entity.getBochaBaseUrl());
        vo.setTavilyBaseUrl(entity == null ? runtimeConfig.getTavilyBaseUrl() : entity.getTavilyBaseUrl());
        vo.setTavilySearchDepth(entity == null ? runtimeConfig.getTavilySearchDepth() : entity.getTavilySearchDepth());
        vo.setDefaultLimit(entity == null ? runtimeConfig.getDefaultLimit() : entity.getDefaultLimit());
        vo.setMaxLimit(entity == null ? runtimeConfig.getMaxLimit() : entity.getMaxLimit());
        vo.setRequestTimeoutSeconds(entity == null
                ? runtimeConfig.getRequestTimeoutSeconds() : entity.getRequestTimeoutSeconds());
        vo.setBochaApiKeyConfigured(hasText(runtimeConfig.getApiKey())
                || (entity != null && hasText(entity.getBochaApiKeyEncrypted())));
        vo.setTavilyApiKeyConfigured(hasText(runtimeConfig.getTavilyApiKey())
                || (entity != null && hasText(entity.getTavilyApiKeyEncrypted())));
        vo.setDeepseekApiKeyConfigured(hasText(runtimeConfig.getDeepseekApiKey())
                || (entity != null && hasText(entity.getDeepseekApiKeyEncrypted())));
        return vo;
    }

    private String normalizeProvider(String provider) {
        String normalized = provider == null || provider.isBlank()
                ? "BOCHA" : provider.trim().toUpperCase(Locale.ROOT);
        if (!NewsSearchService.PROVIDER_SELECTIONS.contains(normalized)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的搜索 Provider: " + provider);
        }
        return normalized;
    }

    private String normalizeTavilyDepth(String depth) {
        String normalized = depth == null || depth.isBlank() ? "basic" : depth.trim();
        if (!TAVILY_DEPTHS.contains(normalized)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的 Tavily 搜索深度: " + depth);
        }
        return normalized;
    }

    private String normalizeUrl(String url, String defaultValue) {
        String value = url == null || url.isBlank() ? defaultValue : url.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    private int clamp(Integer value, int min, int max, int defaultValue) {
        int v = value == null ? defaultValue : value;
        return Math.clamp(v, min, max);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
