package com.agentinvest.market.sentiment;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 市场情绪 MVP 的评分与缓存参数。
 */
@Data
@ConfigurationProperties(prefix = "app.market-sentiment")
public class MarketSentimentProperties {

    private boolean enabled = true;
    private boolean limitPoolsEnabled = true;
    private int limitPoolMaxAgeMinutes = 8;
    private long cacheTtlDays = 30;
    private long closedSnapshotRetentionDays = 30;
    private long staleAfterMinutes = 10;
    private long unavailableAfterMinutes = 20;
    private int warmingUpUntilMinuteOfDay = 580;
    private double minimumActiveRatio = 0.70D;
    private int confidenceFullSampleSize = 1000;
    private double limitSmoothing = 5D;
    private double extremeSmoothing = 20D;
    private double averageChangeScale = 2D;
}
