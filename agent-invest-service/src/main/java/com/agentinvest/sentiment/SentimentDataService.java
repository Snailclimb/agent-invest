package com.agentinvest.sentiment;

import com.agentinvest.market.util.StockCodeNormalizer;
import com.agentinvest.sentiment.model.GubaPostWithComments;
import com.agentinvest.sentiment.model.SentimentDataCache;
import com.agentinvest.sentiment.model.SentimentPrefetchResult;
import com.agentinvest.sentiment.model.SentimentPrefetchResult.SourceStatus;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.model.GubaComment;
import com.stock.crawler.model.GubaPost;
import com.stock.crawler.model.ResearchReport;
import com.stock.crawler.service.GubaService;
import com.stock.crawler.service.ResearchReportService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 舆情数据服务
 * 负责研报和股吧数据的爬取、缓存和获取
 */
@Slf4j
@Service
public class SentimentDataService {

    private static final String RESEARCH_CACHE_KEY_PREFIX = "sentiment:research:";
    private static final String GUBA_CACHE_KEY_PREFIX = "sentiment:guba:posts:";
    private static final String GUBA_HOT_COMMENTS_KEY_PREFIX = "sentiment:guba:hot_comments:";

    private final StringRedisTemplate redisTemplate;
    private final SentimentDataConfig config;
    private final ObjectMapper objectMapper;

    // 爬虫服务（纯 Java 实现，无需 Spring 注入）
    private final ResearchReportService researchReportService;
    private final GubaService gubaService;
    private final Semaphore commentPermits;

    public SentimentDataService(
            StringRedisTemplate redisTemplate,
            SentimentDataConfig config,
            ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.config = config;
        this.objectMapper = objectMapper;
        this.researchReportService = new ResearchReportService();
        this.gubaService = new GubaService();
        this.commentPermits = new Semaphore(Math.max(1, config.getGubaCommentsParallelism()), true);
    }

    // ==================== 研报数据 ====================

    /**
     * 获取研报数据（优先从缓存，过期则重新爬取）
     */
    public List<ResearchReport> getResearchReports(String stockCode) {
        List<ResearchReport> cached = readFreshCache(RESEARCH_CACHE_KEY_PREFIX, stockCode,
                config.getResearchCacheTtl(), new TypeReference<SentimentDataCache<List<ResearchReport>>>() {});
        return cached != null ? cached : fetchAndCacheResearchReports(stockCode);
    }

    public List<ResearchReport> fetchAndCacheResearchReports(String stockCode) {
        return fetchResearch(stockCode, () -> !Thread.currentThread().isInterrupted()).data();
    }

    private FetchResult<ResearchReport> fetchResearch(String stockCode, BooleanSupplier active) {
        try {
            var response = researchReportService.getResearchReports(stockCode, config.getResearchReportsLimit(), 1);
            if (response == null || response.getData() == null) {
                return new FetchResult<>(List.of(), SourceStatus.FAILED);
            }
            List<ResearchReport> reports = response.getData();
            if (!active.getAsBoolean()) return new FetchResult<>(List.of(), SourceStatus.INTERRUPTED);
            boolean cached = writeCache(RESEARCH_CACHE_KEY_PREFIX, stockCode, reports, config.getResearchRedisTtl());
            return new FetchResult<>(reports, cached ? SourceStatus.FETCHED : SourceStatus.CACHE_FAILED);
        } catch (IOException ex) {
            log.warn("fetch_research_reports_failed stockCode={} message={}", stockCode, ex.getMessage());
            return new FetchResult<>(List.of(), SourceStatus.FAILED);
        }
    }

    // ==================== 股吧数据 ====================

    /**
     * 获取股吧精选帖子（优先从缓存，过期则重新爬取）
     */
    public List<GubaPostWithComments> getGubaPosts(String stockCode) {
        List<GubaPostWithComments> cached = readFreshCache(GUBA_CACHE_KEY_PREFIX, stockCode,
                config.getGubaCacheTtl(), new TypeReference<SentimentDataCache<List<GubaPostWithComments>>>() {});
        return cached != null ? cached : fetchAndCacheGubaPosts(stockCode);
    }

    /**
     * 爬取并缓存股吧数据（带高阅读量过滤）
     */
    public List<GubaPostWithComments> fetchAndCacheGubaPosts(String stockCode) {
        return fetchGuba(stockCode, () -> !Thread.currentThread().isInterrupted()).data();
    }

    private FetchResult<GubaPostWithComments> fetchGuba(String stockCode, BooleanSupplier active) {
        try {
            log.info("fetching_guba_posts stockCode={}", stockCode);

            // 1. 获取帖子列表（获取更多以便过滤）
            List<GubaPost> allPosts = gubaService.getPostList(stockCode, 50, 1);
            if (allPosts == null) return new FetchResult<>(List.of(), SourceStatus.FAILED);
            if (!active.getAsBoolean()) return new FetchResult<>(List.of(), SourceStatus.INTERRUPTED);
            AtomicInteger commentFailures = new AtomicInteger();

            // 2. 按阅读量过滤和排序
            List<GubaPost> hotPosts = filterAndSortByReadCount(allPosts);

            // 3. 预热与前台共享限额，避免多批评论同时挤占财务等请求的东财限流队列。
            GubaPostWithComments[] slots = new GubaPostWithComments[hotPosts.size()];
            List<Thread> workers = new ArrayList<>(hotPosts.size());
            for (int i = 0; i < hotPosts.size(); i++) {
                final int idx = i;
                final GubaPost post = hotPosts.get(i);
                workers.add(Thread.startVirtualThread(() -> {
                    try {
                        commentPermits.acquire();
                        try {
                            if (!active.getAsBoolean()) throw new InterruptedException();
                            slots[idx] = new GubaPostWithComments(post, fetchTopComments(post.getPostId()));
                            randomDelay();
                        } finally {
                            commentPermits.release();
                        }
                    } catch (InterruptedException e) {
                        commentFailures.incrementAndGet();
                        Thread.currentThread().interrupt();
                    } catch (Exception e) {
                        commentFailures.incrementAndGet();
                        slots[idx] = new GubaPostWithComments(post, List.of());
                        log.warn("prefetch_comments_failed postId={} message={}", post.getPostId(), e.getMessage());
                    }
                }));
            }
            // 父线程被中断（典型路径：pipeline 超时后 shutdownNow 中断 supplemental Agent）：
            // 中断所有仍在跑的 worker，丢弃 partial 结果且不写缓存（避免后人读到半成品）。
            boolean interrupted = false;
            for (Thread t : workers) {
                try {
                    t.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    interrupted = true;
                    // 父线程 flag 已 set，后续 join 会立即抛、循环快速结束；中断处理统一放到下面。
                }
            }
            if (interrupted) {
                // 向所有 worker 发 interrupt 信号，并清父线程 flag 有界等待它们退出。
                // 避免父线程返回后 worker 仍在后台继续烧 HTTP 请求。worker 是否立即停取决于
                // gubaService.getComments 的 HTTP 是否响应中断；给 5s，超时则放弃等待（worker 最终
                // 随 I/O 完成或 JVM 退出而结束），log 真实停了几个，不假装全部已停。
                for (Thread w : workers) {
                    w.interrupt();
                }
                // 全局 deadline：不论多少 worker，中断清理的总等待 = gubaInterruptWaitTimeout。
                // 避免按 worker 数线性累加（默认 10 热帖 × 5s = 50s 的最坏情况）。每个 worker
                // 只拿剩余预算 join，超时则放弃等待。
                Thread.interrupted();
                long deadline = System.currentTimeMillis()
                        + Math.max(1L, config.getGubaInterruptWaitTimeout().toMillis());
                for (Thread w : workers) {
                    long remaining = deadline - System.currentTimeMillis();
                    if (remaining <= 0) break;
                    try {
                        w.join(remaining);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                Thread.currentThread().interrupt();
                // 统计发生在 interrupt + 有界等待之后，命名为 completedAtReturn（不是 before）：
                // 它包含“中断后才从 getComments 返回并写入 slot”的协作式 worker。
                int completedAtReturn = 0;
                for (GubaPostWithComments pwc : slots) {
                    if (pwc != null) completedAtReturn++;
                }
                int stopped = 0;
                for (Thread w : workers) {
                    if (!w.isAlive()) stopped++;
                }
                log.warn("fetch_guba_posts_interrupted stockCode={} hotPosts={} completedAtReturn={} workersStopped={}/{}",
                        stockCode, hotPosts.size(), completedAtReturn, stopped, workers.size());
                return new FetchResult<>(List.of(), SourceStatus.INTERRUPTED);
            }
            List<GubaPostWithComments> postsWithComments = new ArrayList<>(slots.length);
            for (GubaPostWithComments pwc : slots) {
                if (pwc != null) {
                    postsWithComments.add(pwc);
                }
            }

            if (!active.getAsBoolean()) return new FetchResult<>(List.of(), SourceStatus.INTERRUPTED);
            if (commentFailures.get() > 0) {
                // 部分评论失败仍可供本次前台展示，但不能缓存成完整新鲜结果。
                return new FetchResult<>(postsWithComments, SourceStatus.PARTIAL);
            }
            boolean cached = writeCache(GUBA_CACHE_KEY_PREFIX, stockCode, postsWithComments, config.getGubaRedisTtl());
            return new FetchResult<>(postsWithComments, cached ? SourceStatus.FETCHED : SourceStatus.CACHE_FAILED);
        } catch (IOException ex) {
            log.warn("fetch_guba_posts_failed stockCode={} message={}", stockCode, ex.getMessage());
            return new FetchResult<>(List.of(), SourceStatus.FAILED);
        }
    }

    /**
     * 按阅读量过滤和排序帖子
     * 策略：阅读量 > 阈值 或 Top N
     */
    private List<GubaPost> filterAndSortByReadCount(List<GubaPost> posts) {
        if (posts == null || posts.isEmpty()) {
            return new ArrayList<>();
        }

        // 按阅读量降序排序
        List<GubaPost> sorted = posts.stream()
                .filter(p -> p.getReadCount() != null)
                .sorted(Comparator.comparingInt(GubaPost::getReadCount).reversed())
                .toList();

        // 先保留超过阈值的热帖，不足时用阅读量 Top N 兜底，避免冷门股没有可分析帖子。
        List<GubaPost> filtered = new ArrayList<>();
        int threshold = config.getGubaReadCountThreshold();
        int limit = config.getGubaTopPostsLimit();

        for (GubaPost post : sorted) {
            if (filtered.size() >= limit) {
                break;
            }
            if (post.getReadCount() >= threshold) {
                filtered.add(post);
            }
        }
        for (GubaPost post : sorted) {
            if (filtered.size() >= limit) {
                break;
            }
            if (post.getReadCount() < threshold) {
                filtered.add(post);
            }
        }

        log.debug("guba_posts_filtered total={} filtered={} threshold={}", 
                posts.size(), filtered.size(), threshold);
        return filtered;
    }

    /**
     * 获取帖子的精选评论（Top N 高赞评论）
     */
    private List<GubaComment> fetchTopComments(String postId) throws IOException {
        if (postId == null || postId.isBlank()) throw new IOException("missing post id");
        List<GubaComment> comments = gubaService.getComments(postId, 20, 1);
        if (comments == null) throw new IOException("missing comments response");
        return comments.stream()
                .filter(c -> c.getContent() != null && !c.getContent().isBlank())
                .sorted(Comparator.comparingInt((GubaComment c) -> c.getLikeCount() != null ? c.getLikeCount() : 0).reversed())
                .limit(config.getGubaCommentsPerPost()).toList();
    }

    private static String cacheStockCode(String stockCode) {
        // Stream 传交易所前缀，Agent 传裸码。只合并可无歧义还原的代码，保留 sh000001 等指数前缀。
        String qualified = StockCodeNormalizer.normalizeStockCode(stockCode);
        String bare = StockCodeNormalizer.stripExchangePrefix(qualified);
        return qualified.equals(StockCodeNormalizer.normalizeStockCode(bare)) ? bare : qualified;
    }

    private <T> List<T> readFreshCache(String prefix, String stockCode, java.time.Duration ttl,
                                     TypeReference<SentimentDataCache<List<T>>> type) {
        String cacheCode = cacheStockCode(stockCode);
        try {
            String json = redisTemplate.opsForValue().get(prefix + cacheCode);
            if (json == null) return null;
            SentimentDataCache<List<T>> cache = objectMapper.readValue(json, type);
            if (cache != null && cacheCode.equals(cache.getStockCode()) && cache.getFetchedAt() > 0
                    && cache.getFetchedAt() <= System.currentTimeMillis() && !cache.isExpired(ttl.toMillis())) {
                return cache.getData();
            }
        } catch (Exception ex) {
            log.warn("sentiment_cache_read_failed key={} message={}", prefix + cacheCode, ex.getMessage());
        }
        return null;
    }

    private boolean writeCache(String prefix, String stockCode, Object data, java.time.Duration ttl) {
        String cacheCode = cacheStockCode(stockCode);
        try {
            String json = objectMapper.writeValueAsString(new SentimentDataCache<>(data, cacheCode));
            redisTemplate.opsForValue().set(prefix + cacheCode, json, Expiration.from(ttl));
            return true;
        } catch (Exception ex) {
            log.warn("sentiment_cache_write_failed key={} message={}", prefix + cacheCode, ex.getMessage());
            return false;
        }
    }

    private record FetchResult<T>(List<T> data, SourceStatus status) {}

    // ==================== 热帖评论 ====================

    /**
     * 获取热度最高的前 3 个帖子的评论（优先从缓存，过期则重新爬取）
     * 缓存有效期与股吧帖子相同，默认1小时
     *
     * 注意：此处的“综合热度 top3 帖子 + 每帖 20 条评论”语义与 fetchAndCacheGubaPosts
     *（阅读量过滤的 top10 帖子 + 每帖 top5 评论）不同，二者选取/排序/评论数都不同，
     * 不能互相派生。曾尝试用 fetchAndCacheGubaPosts 的结果派生 top3，会把证据量从 ~60 条
     * 降到 3 条并改变排序语义，故保留独立抓取链路。
     */
    public List<GubaComment> getTop3PostComments(String stockCode) {
        String cacheKey = GUBA_HOT_COMMENTS_KEY_PREFIX + stockCode;

        String cached = redisTemplate.opsForValue().get(cacheKey);
        if (cached != null) {
            try {
                SentimentDataCache<List<GubaComment>> cacheData = objectMapper.readValue(
                        cached,
                        new TypeReference<>() {}
                );
                if (!cacheData.isExpired(config.getGubaCacheTtl().toMillis())) {
                    log.debug("guba_hot_comments_cache_hit stockCode={} age={}", stockCode, cacheData.getAgeDescription());
                    return cacheData.getData();
                }
                log.info("guba_hot_comments_cache_expired stockCode={} age={}", stockCode, cacheData.getAgeDescription());
            } catch (JsonProcessingException e) {
                log.warn("guba_hot_comments_cache_parse_failed stockCode={} message={}", stockCode, e.getMessage());
            }
        }

        return fetchAndCacheTop3Comments(stockCode);
    }

    /**
     * 爬取并缓存热度最高前 3 个帖子的评论
     */
    private List<GubaComment> fetchAndCacheTop3Comments(String stockCode) {
        try {
            log.info("fetching_guba_top3_comments stockCode={}", stockCode);
            List<GubaComment> comments = gubaService.getTop3PostComments(stockCode);
            if (comments == null) {
                comments = new ArrayList<>();
            }

            String cacheKey = GUBA_HOT_COMMENTS_KEY_PREFIX + stockCode;
            SentimentDataCache<List<GubaComment>> cacheData = new SentimentDataCache<>(comments, stockCode);
            try {
                String json = objectMapper.writeValueAsString(cacheData);
                redisTemplate.opsForValue().set(
                        cacheKey,
                        json,
                        Expiration.from(config.getGubaRedisTtl())
                );
            } catch (JsonProcessingException e) {
                log.warn("cache_guba_hot_comments_failed stockCode={} message={}", stockCode, e.getMessage());
            }

            log.info("guba_top3_comments_fetched stockCode={} count={}", stockCode, comments.size());
            return comments;

        } catch (IOException e) {
            log.error("fetch_guba_top3_comments_failed stockCode={} message={}", stockCode, e.getMessage(), e);
            return new ArrayList<>();
        }
    }

    // ==================== 预取接口 ====================

    /**
     * 预取所有舆情数据（用于 Redis Stream 消费者调用）
     */
    public SentimentPrefetchResult prefetchData(String stockCode) {
        if (Thread.currentThread().isInterrupted()) {
            return new SentimentPrefetchResult(SourceStatus.INTERRUPTED, SourceStatus.INTERRUPTED);
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(1, config.getPrefetchTimeout().toMillis()));
        AtomicBoolean active = new AtomicBoolean(true);
        BooleanSupplier mayFetchOrCache = () -> active.get() && System.nanoTime() < deadline && !Thread.currentThread().isInterrupted();
        FutureTask<SourceStatus> research = new FutureTask<>(() -> {
            if (!mayFetchOrCache.getAsBoolean()) return SourceStatus.INTERRUPTED;
            var cached = readFreshCache(RESEARCH_CACHE_KEY_PREFIX, stockCode, config.getResearchCacheTtl(),
                    new TypeReference<SentimentDataCache<List<ResearchReport>>>() {});
            if (cached != null) return SourceStatus.CACHED;
            if (!mayFetchOrCache.getAsBoolean()) return SourceStatus.INTERRUPTED;
            return fetchResearch(stockCode, mayFetchOrCache).status();
        });
        FutureTask<SourceStatus> guba = new FutureTask<>(() -> {
            if (!mayFetchOrCache.getAsBoolean()) return SourceStatus.INTERRUPTED;
            var cached = readFreshCache(GUBA_CACHE_KEY_PREFIX, stockCode, config.getGubaCacheTtl(),
                    new TypeReference<SentimentDataCache<List<GubaPostWithComments>>>() {});
            if (cached != null) return SourceStatus.CACHED;
            if (!mayFetchOrCache.getAsBoolean()) return SourceStatus.INTERRUPTED;
            return fetchGuba(stockCode, mayFetchOrCache).status();
        });
        Thread.startVirtualThread(research);
        Thread.startVirtualThread(guba);
        try {
            return new SentimentPrefetchResult(awaitSource(research, deadline), awaitSource(guba, deadline));
        } finally {
            active.set(false);
            research.cancel(true);
            guba.cancel(true);
        }
    }

    private SourceStatus awaitSource(FutureTask<SourceStatus> task, long deadline) {
        try {
            // 已完成的来源不因另一来源耗尽预算而被误记超时。
            return task.isDone() ? task.get() : task.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException ex) {
            return SourceStatus.TIMED_OUT;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return SourceStatus.INTERRUPTED;
        } catch (ExecutionException ex) {
            log.warn("prefetch_source_failed message={}", ex.getCause().getMessage());
            return SourceStatus.FAILED;
        }
    }

    /** 两个来源分别校验抓取时间；Redis key 尚未过期不代表数据仍然新鲜。 */
    public boolean isCacheFresh(String stockCode) {
        return readFreshCache(RESEARCH_CACHE_KEY_PREFIX, stockCode, config.getResearchCacheTtl(),
                new TypeReference<SentimentDataCache<List<ResearchReport>>>() {}) != null
                && readFreshCache(GUBA_CACHE_KEY_PREFIX, stockCode, config.getGubaCacheTtl(),
                new TypeReference<SentimentDataCache<List<GubaPostWithComments>>>() {}) != null;
    }

    // ==================== 格式化工具 ====================

    /**
     * 将研报格式化为 Markdown 表格
     */
    public String formatResearchReportsToMarkdown(List<ResearchReport> reports) {
        if (reports == null || reports.isEmpty()) {
            return "暂无研报数据";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("| 发布日期 | 券商 | 研究员 | 评级 | 预测EPS | 标题 |\n");
        sb.append("| --- | --- | --- | --- | --- | --- |\n");

        for (ResearchReport r : reports) {
            sb.append("| ");
            sb.append(r.getPublishDate() != null ? r.getPublishDate() : "-");
            sb.append(" | ");
            sb.append(r.getOrgSName() != null ? r.getOrgSName() : "-");
            sb.append(" | ");
            sb.append(r.getResearcher() != null ? r.getResearcher() : "-");
            sb.append(" | ");
            sb.append(r.getEmRatingName() != null ? r.getEmRatingName() : "-");
            sb.append(" | ");
            sb.append(r.getPredictThisYearEps() != null ? r.getPredictThisYearEps() : "-");
            sb.append(" | ");
            sb.append(r.getTitle() != null ? truncate(r.getTitle(), 30) : "-");
            sb.append(" |\n");
        }

        return sb.toString();
    }

    /**
     * 将股吧帖子格式化为文本
     */
    public String formatGubaPostsToText(List<GubaPostWithComments> posts) {
        if (posts == null || posts.isEmpty()) {
            return "暂无股吧舆情数据";
        }

        StringBuilder sb = new StringBuilder();
        int index = 1;
        for (GubaPostWithComments pwc : posts) {
            GubaPost post = pwc.getPost();
            sb.append(String.format("### %d. %s\n", index++, post.getTitle() != null ? post.getTitle() : "无标题"));
            sb.append(String.format("- 阅读: %d | 评论: %d | 点赞: %d\n",
                    post.getReadCount() != null ? post.getReadCount() : 0,
                    post.getCommentCount() != null ? post.getCommentCount() : 0,
                    post.getLikeCount() != null ? post.getLikeCount() : 0));

            if (pwc.getTopComments() != null && !pwc.getTopComments().isEmpty()) {
                sb.append("- 热门评论:\n");
                for (GubaComment comment : pwc.getTopComments()) {
                    String content = comment.getContent() != null ? truncate(comment.getContent(), 100) : "";
                    sb.append(String.format("  > %s (赞:%d)\n", content, 
                            comment.getLikeCount() != null ? comment.getLikeCount() : 0));
                }
            }
            sb.append("\n");
        }

        return sb.toString();
    }

    private String truncate(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength) + "...";
    }

    /**
     * 随机延迟 100-500ms，防止反爬
     */
    @SuppressWarnings("BusyWait")
    private void randomDelay() {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextInt(100, 500));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
