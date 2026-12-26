package com.agentinvest.sentiment.model;

import com.stock.crawler.model.ResearchReport;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.List;

/**
 * 舆情数据缓存包装。
 *
 * @param <T> 缓存数据类型
 */
@Getter
@Setter
@JsonIgnoreProperties(ignoreUnknown = true)
public class SentimentDataCache<T> {

    /**
     * 缓存数据。
     */
    private T data;

    /**
     * 抓取时间戳，单位毫秒。
     */
    private long fetchedAt;

    /**
     * 股票代码。
     */
    private String stockCode;

    public SentimentDataCache() {
    }

    public SentimentDataCache(T data, String stockCode) {
        this.data = data;
        this.stockCode = stockCode;
        this.fetchedAt = Instant.now().toEpochMilli();
    }

    /**
     * 判断缓存是否过期
     *
     * @param ttlMillis 有效期（毫秒）
     * @return true 如果已过期
     */
    public boolean isExpired(long ttlMillis) {
        return (Instant.now().toEpochMilli() - fetchedAt) > ttlMillis;
    }

    /**
     * 获取数据年龄（毫秒）
     */
    @JsonIgnore
    public long getAgeMillis() {
        return Instant.now().toEpochMilli() - fetchedAt;
    }

    /**
     * 获取格式化的数据年龄描述
     */
    @JsonIgnore
    public String getAgeDescription() {
        long ageMinutes = getAgeMillis() / 60000;
        if (ageMinutes < 60) {
            return ageMinutes + "分钟前";
        }
        long ageHours = ageMinutes / 60;
        if (ageHours < 24) {
            return ageHours + "小时前";
        }
        return (ageHours / 24) + "天前";
    }

    @Override
    public String toString() {
        return "SentimentDataCache{" +
                "stockCode='" + stockCode + '\'' +
                ", age=" + getAgeDescription() +
                ", hasData=" + (data != null) +
                '}';
    }

    /**
     * 研报缓存类型别名
     */
    public static class ResearchReportCache extends SentimentDataCache<List<ResearchReport>> {
        public ResearchReportCache() {
            super();
        }

        public ResearchReportCache(List<ResearchReport> data, String stockCode) {
            super(data, stockCode);
        }
    }

    /**
     * 股吧帖子缓存类型别名
     */
    public static class GubaPostsCache extends SentimentDataCache<List<GubaPostWithComments>> {
        public GubaPostsCache() {
            super();
        }

        public GubaPostsCache(List<GubaPostWithComments> data, String stockCode) {
            super(data, stockCode);
        }
    }
}
