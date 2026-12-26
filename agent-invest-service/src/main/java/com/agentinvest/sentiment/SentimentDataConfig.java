package com.agentinvest.sentiment;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 舆情数据配置。
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "app.sentiment")
public class SentimentDataConfig {

    /**
     * 研报缓存有效期。
     */
    private Duration researchCacheTtl = Duration.ofHours(12);

    /**
     * 研报 Redis 存储 TTL。
     */
    private Duration researchRedisTtl = Duration.ofHours(24);

    /**
     * 股吧缓存有效期。
     */
    private Duration gubaCacheTtl = Duration.ofHours(1);

    /**
     * 股吧 Redis 存储 TTL。
     */
    private Duration gubaRedisTtl = Duration.ofHours(4);

    /**
     * 股吧帖子阅读量阈值，低于此值的帖子仅作为 Top N 兜底。
     */
    private int gubaReadCountThreshold = 10000;

    /**
     * 股吧热帖数量上限。
     */
    private int gubaTopPostsLimit = 10;

    /**
     * 每篇帖子获取的评论数量上限。
     */
    private int gubaCommentsPerPost = 5;

    /**
     * 抓取股吧热帖评论的并发度。用虚拟线程并行抓取、Semaphore 限流，
     * 把“为每个热帖串行抓评论”改成有界并行，平衡提速与反爬风险。
     */
    private int gubaCommentsParallelism = 5;

    /**
     * fetchAndCacheGubaPosts 被中断后等待 worker 退出的总预算（不论 worker 数）。
     * 避免按 worker 数线性累加（如 10 热帖 × per-worker 5s = 50s）；超时则放弃等待，
     * worker 最终随 I/O 完成或 JVM 退出而结束。
     */
    private java.time.Duration gubaInterruptWaitTimeout = java.time.Duration.ofSeconds(5);

    /**
     * 研报获取数量上限。
     */
    private int researchReportsLimit = 10;

    /**
     * Redis Stream Key。
     */
    private String streamKey = "stream:stock:crawl";

    /**
     * Redis Stream Consumer Group。
     */
    private String consumerGroup = "sentiment-crawl-group";

    /** 一次预热中两个来源共享的等待预算，超时尝试取消。 */
    private Duration prefetchTimeout = Duration.ofSeconds(90);

    /** Stream 正文条数硬上限；允许丢弃尚未消费的旧预热请求。 */
    private long streamMaxLength = 10000;

    /** 超过该排队年龄的消息直接 ACK 丢弃，由前台按需补取。 */
    private Duration streamTaskMaxAge = Duration.ofMinutes(30);
}
