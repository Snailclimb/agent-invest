package com.agentinvest.research;

import com.agentinvest.agent.util.HashUtils;
import com.agentinvest.agent.util.JsonUtils;
import com.agentinvest.common.util.StringUtils;
import com.agentinvest.research.entity.ResearchReportCacheEntity;
import com.agentinvest.research.model.ResearchItem;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

@Slf4j
@Component
@RequiredArgsConstructor
public class ResearchCacheManager {

    private final ResearchReportCacheService researchReportCacheService;

    @Value("${app.research.hybrid.cache-limit:60}")
    private Integer cacheLimit;

    @Value("${app.research.hybrid.expire-hours:72}")
    private Integer expireHours;

    @Getter
    @Value("${app.research.hybrid.min-items:6}")
    private Integer minItems;

    public List<ResearchItem> loadRecent(String stockCode) {
        return loadRecent(stockCode, cacheLimit);
    }

    public List<ResearchItem> loadRecent(String stockCode, Integer limit) {
        List<ResearchReportCacheEntity> entities =
                researchReportCacheService.listRecentByStockCode(stockCode, limit);
        return entities.stream().map(this::convertToResearchItem).toList();
    }

    public boolean isCacheUsable(List<ResearchItem> items) {
        if (items == null || items.size() < minItems) {
            return false;
        }
        LocalDateTime latestPublished = items.stream()
                .map(ResearchItem::getPublishedAt)
                .filter(Objects::nonNull)
                .max(LocalDateTime::compareTo)
                .orElse(null);
        if (latestPublished == null) {
            return false;
        }
        long ageHours = ChronoUnit.HOURS.between(latestPublished, LocalDateTime.now());
        return ageHours <= expireHours;
    }

    public void persistBatch(String stockCode, String stockName, List<ResearchItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        int persistedCount = 0;
        for (ResearchItem item : items) {
            String title = StringUtils.safeText(item.getTitle());
            if (title.isBlank()) {
                continue;
            }
            String hash = HashUtils.contentHash(item.getSource(), title, item.getUrl());
            String rawPayload = JsonUtils.normalizeJsonPayload(item.getRawPayload());
            ResearchReportCacheEntity entity = ResearchReportCacheEntity.builder()
                    .stockCode(stockCode)
                    .stockName(stockName)
                    .source(StringUtils.safeText(item.getSource()))
                    .title(title)
                    .summary(StringUtils.safeText(item.getSummary()))
                    .url(StringUtils.safeText(item.getUrl()))
                    .publishedAt(item.getPublishedAt())
                    .fetchedAt(now)
                    .contentHash(hash)
                    .rawPayload(rawPayload)
                    .build();
            researchReportCacheService.upsertOne(entity);
            persistedCount++;
        }
        log.info("research_cache_persist_done stockCode={} itemCount={} persistedCount={}",
                stockCode, items.size(), persistedCount);
    }

    private ResearchItem convertToResearchItem(ResearchReportCacheEntity entity) {
        return ResearchItem.builder()
                .source(entity.getSource())
                .title(entity.getTitle())
                .summary(entity.getSummary())
                .url(entity.getUrl())
                .publishedAt(entity.getPublishedAt())
                .fetchedAt(entity.getFetchedAt())
                .rawPayload(entity.getRawPayload())
                .build();
    }

}
