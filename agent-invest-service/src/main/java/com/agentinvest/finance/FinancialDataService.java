package com.agentinvest.finance;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.model.FinancialIndicator;
import com.stock.crawler.model.ShareholderConcentration;
import com.stock.crawler.service.FinancialService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class FinancialDataService {

    private static final String CACHE_KEY_FINANCIAL = "finance:indicators:";
    private static final String CACHE_KEY_SHAREHOLDER = "finance:shareholder:";

    private static final Duration FINANCIAL_CACHE_TTL = Duration.ofHours(4);
    private static final Duration SHAREHOLDER_CACHE_TTL = Duration.ofHours(6);

    private final FinancialService financialService;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public FinancialDataService(FinancialService financialService,
                                StringRedisTemplate redisTemplate,
                                ObjectMapper objectMapper) {
        this.financialService = financialService;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public List<FinancialIndicator> getFinancialIndicators(String stockCode, int count) {
        String cacheKey = CACHE_KEY_FINANCIAL + stockCode + ":" + count;

        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null) {
            try {
                return objectMapper.readValue(cached, new TypeReference<>() {});
            } catch (Exception e) {
                log.warn("financial_cache_parse_failed stockCode={} message={}", stockCode, e.getMessage());
            }
        }

        try {
            List<FinancialIndicator> data = financialService.getMainFinancialIndicators(stockCode, count);
            cacheData(cacheKey, data, FINANCIAL_CACHE_TTL);
            return data;
        } catch (IOException e) {
            log.error("financial_indicators_fetch_failed stockCode={} message={}", stockCode, e.getMessage(), e);
            return new ArrayList<>();
        }
    }

    public List<ShareholderConcentration> getShareholderConcentration(String stockCode, int count) {
        String cacheKey = CACHE_KEY_SHAREHOLDER + stockCode + ":" + count;

        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null) {
            try {
                return objectMapper.readValue(cached, new TypeReference<>() {});
            } catch (Exception e) {
                log.warn("shareholder_cache_parse_failed stockCode={} message={}", stockCode, e.getMessage());
            }
        }

        try {
            List<ShareholderConcentration> data = financialService.getShareholderConcentration(stockCode, count);
            cacheData(cacheKey, data, SHAREHOLDER_CACHE_TTL);
            return data;
        } catch (IOException e) {
            log.error("shareholder_concentration_fetch_failed stockCode={} message={}", stockCode, e.getMessage(), e);
            return new ArrayList<>();
        }
    }

    public String formatFinancialIndicators(String stockCode, List<FinancialIndicator> indicators) {
        return financialService.formatFinancialIndicators(indicators);
    }

    public String formatShareholderConcentration(List<ShareholderConcentration> data) {
        return financialService.formatShareholderConcentration(data);
    }

    private <T> void cacheData(String key, T data, Duration ttl) {
        try {
            String json = objectMapper.writeValueAsString(data);
            redisTemplate.opsForValue().set(key, json, ttl);
        } catch (Exception e) {
            log.warn("finance_cache_write_failed key={} message={}", key, e.getMessage());
        }
    }
}
