package com.agentinvest.research;

import com.agentinvest.research.ResearchConstants;
import com.agentinvest.agent.util.JsonUtils;
import com.agentinvest.research.model.HybridResearchResult;
import com.agentinvest.research.model.ResearchItem;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Component
@RequiredArgsConstructor
public class ResearchFreshnessCalculator {

    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Value("${app.research.hybrid.strong-threshold-hours:72}")
    private Integer strongThresholdHours;

    public HybridResearchResult buildResult(List<ResearchItem> items) {
        List<ResearchItem> sortedItems = sortByPublishedTime(items);

        LocalDateTime latestPublished = findLatestPublishedTime(sortedItems);
        long latestAgeHours = calculateAgeHours(latestPublished);
        boolean hasMissingPublishTime = hasMissingPublishTime(sortedItems);

        String freshnessLevel = determineFreshnessLevel(latestPublished, latestAgeHours);
        boolean strongAllowed = isStrongRecommendationAllowed(latestPublished, latestAgeHours, hasMissingPublishTime);
        String penaltyReason = buildPenaltyReason(latestPublished, latestAgeHours, hasMissingPublishTime, strongAllowed);

        String freshnessSummary = buildFreshnessSummary(
                latestPublished, latestAgeHours, hasMissingPublishTime, freshnessLevel, sortedItems.size());
        String snapshot = JsonUtils.toJsonSilently(
                sortedItems.stream().limit(ResearchConstants.SNAPSHOT_ITEM_LIMIT).toList());

        return HybridResearchResult.builder()
                .items(sortedItems)
                .snapshotJson(snapshot)
                .freshnessSummary(freshnessSummary)
                .freshnessLevel(freshnessLevel)
                .strongRecommendationAllowed(strongAllowed)
                .penaltyReason(penaltyReason)
                .build();
    }

    private List<ResearchItem> sortByPublishedTime(List<ResearchItem> items) {
        List<ResearchItem> sorted = new ArrayList<>(items == null ? new ArrayList<>() : items);
        sorted.sort(Comparator.comparing(
                ResearchItem::getPublishedAt,
                Comparator.nullsLast(LocalDateTime::compareTo)).reversed());
        return sorted;
    }

    private LocalDateTime findLatestPublishedTime(List<ResearchItem> items) {
        return items.stream()
                .map(ResearchItem::getPublishedAt)
                .filter(value -> value != null)
                .max(LocalDateTime::compareTo)
                .orElse(null);
    }

    private long calculateAgeHours(LocalDateTime publishedAt) {
        if (publishedAt == null) {
            return Long.MAX_VALUE;
        }
        return Math.max(0, ChronoUnit.HOURS.between(publishedAt, LocalDateTime.now()));
    }

    private boolean hasMissingPublishTime(List<ResearchItem> items) {
        return items.stream().anyMatch(item -> item.getPublishedAt() == null);
    }

    private String determineFreshnessLevel(LocalDateTime latestPublished, long latestAgeHours) {
        if (latestPublished == null) {
            return ResearchConstants.FRESHNESS_UNKNOWN;
        }
        if (latestAgeHours <= 24) {
            return ResearchConstants.FRESHNESS_HIGH;
        }
        if (latestAgeHours <= strongThresholdHours) {
            return ResearchConstants.FRESHNESS_MEDIUM;
        }
        return ResearchConstants.FRESHNESS_LOW;
    }

    private boolean isStrongRecommendationAllowed(LocalDateTime latestPublished,
                                                  long latestAgeHours,
                                                  boolean hasMissingPublishTime) {
        return latestPublished != null
                && latestAgeHours <= strongThresholdHours
                && !hasMissingPublishTime;
    }

    private String buildPenaltyReason(LocalDateTime latestPublished,
                                      long latestAgeHours,
                                      boolean hasMissingPublishTime,
                                      boolean strongAllowed) {
        if (strongAllowed) {
            return "";
        }
        if (latestPublished == null) {
            return "缺少可验证发布时间，禁止输出强烈结论";
        }
        if (latestAgeHours > strongThresholdHours) {
            return "最新研究信息已超过" + strongThresholdHours + "小时，禁止输出强烈结论";
        }
        if (hasMissingPublishTime) {
            return "存在未标注发布时间的信息，禁止输出强烈结论";
        }
        return "";
    }

    private String buildFreshnessSummary(LocalDateTime latestPublished,
                                         long latestAgeHours,
                                         boolean hasMissingPublishTime,
                                         String freshnessLevel,
                                         int size) {
        String latestText = latestPublished == null ? "未知" : latestPublished.format(DATE_TIME_FORMATTER);
        return String.format(
                "Hybrid研究数据：条目=%d；最新发布时间=%s；距今约=%s小时；时效等级=%s；缺失发布时间=%s",
                size,
                latestText,
                latestPublished == null ? "未知" : String.valueOf(latestAgeHours),
                freshnessLevel,
                hasMissingPublishTime ? "是" : "否"
        );
    }
}
