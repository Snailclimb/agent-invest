package com.agentinvest.sentiment;

import com.agentinvest.sentiment.model.GubaPostWithComments;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.model.GubaComment;
import com.stock.crawler.model.GubaPost;
import com.stock.crawler.service.GubaService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.types.Expiration;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * codex review 的回归保护：
 * - parallelism <=0 时 Semaphore 必须 clamp 到 >=1，否则 worker 永久等 permit、主线程 join 卡死。
 * - 父线程 join 被中断（pipeline 超时 shutdownNow 的真实路径）时，必须返回空 list 且不写 partial cache。
 * - 中断清理的总等待受全局预算约束（不论 worker 数），且 worker 即使忽略 interrupt 也不拖垮父线程。
 */
class SentimentDataServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void fetchAndCacheGubaPostsDoesNotDeadlockWhenParallelismNonPositive() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);

        SentimentDataConfig config = new SentimentDataConfig();
        config.setGubaCommentsParallelism(0); // 触发 clamp（Math.max(1, 0) = 1）

        SentimentDataService service = new SentimentDataService(redis, config, new ObjectMapper());
        injectMockGubaService(service, post("p1", 20000), List.of() /* comments 快速返回空 */);

        // clamp 生效 → 单个 worker 快速完成。若 clamp 被移除，Semaphore(0).acquire() 永久阻塞，
        // join 卡住，这里会超时失败。
        assertTimeoutPreemptively(Duration.ofSeconds(3),
                () -> service.fetchAndCacheGubaPosts("600519"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void fetchAndCacheGubaPosts_returnsEmptyAndSkipsCacheWhenInterruptedDuringJoin() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);

        SentimentDataConfig config = new SentimentDataConfig();
        config.setGubaCommentsParallelism(1);

        SentimentDataService service = new SentimentDataService(redis, config, new ObjectMapper());

        // 让 worker 卡在 getComments（模拟慢 HTTP），把父线程钉在 join 上
        CountDownLatch enteredGetComments = new CountDownLatch(1);
        CountDownLatch releaseGetComments = new CountDownLatch(1);
        GubaService guba = mock(GubaService.class);
        when(guba.getPostList(anyString(), anyInt(), anyInt())).thenReturn(List.of(post("p1", 20000)));
        when(guba.getComments(anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
            enteredGetComments.countDown();
            try {
                releaseGetComments.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return List.<GubaComment>of();
        });
        injectMockGubaService(service, guba);

        AtomicReference<List<GubaPostWithComments>> resultRef = new AtomicReference<>();
        Thread runner = new Thread(() -> resultRef.set(service.fetchAndCacheGubaPosts("600519")));
        runner.start();

        // worker 必须真的进入 getComments，父线程才会卡在 join——否则测试无意义
        assertTrue(enteredGetComments.await(5, TimeUnit.SECONDS),
                "worker 必须进入 getComments，父线程才会卡在 join");

        runner.interrupt(); // 模拟 pipeline 超时后 shutdownNow 中断 supplemental Agent

        runner.join(5_000);
        assertFalse(runner.isAlive(), "父线程应在中断后返回，不应 hang");

        assertThat(resultRef.get())
                .as("中断时应返回空 list，不把 partial 结果交给调用方")
                .isEmpty();
        verify(valueOps, never()).set(anyString(), anyString(), any(Expiration.class));

        releaseGetComments.countDown(); // 释放 worker（若仍在 await），清理后台线程
    }

    @Test
    @SuppressWarnings("unchecked")
    void fetchAndCacheGubaPosts_interruptCleanupRespectsGlobalBudgetWhenWorkerIgnoresInterrupt() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(null);

        SentimentDataConfig config = new SentimentDataConfig();
        config.setGubaCommentsParallelism(2); // 两个 worker 并发
        config.setGubaInterruptWaitTimeout(Duration.ofMillis(500)); // 全局预算调小，加速测试

        SentimentDataService service = new SentimentDataService(redis, config, new ObjectMapper());

        // p1 快速完成；p2 卡住且忽略 interrupt，模拟不响应中断的慢 I/O
        CountDownLatch p2Entered = new CountDownLatch(1);
        CountDownLatch neverRelease = new CountDownLatch(1);
        GubaService guba = mock(GubaService.class);
        when(guba.getPostList(anyString(), anyInt(), anyInt()))
                .thenReturn(List.of(post("p1", 20000), post("p2", 19000)));
        when(guba.getComments(eq("p1"), anyInt(), anyInt())).thenReturn(List.of());
        when(guba.getComments(eq("p2"), anyInt(), anyInt())).thenAnswer(inv -> {
            p2Entered.countDown();
            while (true) {
                try {
                    neverRelease.await();
                    break;
                } catch (InterruptedException e) {
                    // 忽略 interrupt，持续阻塞
                }
            }
            return List.<GubaComment>of();
        });
        injectMockGubaService(service, guba);

        AtomicReference<List<?>> resultRef = new AtomicReference<>();
        Thread runner = new Thread(() -> resultRef.set(service.fetchAndCacheGubaPosts("600519")));
        long start = System.currentTimeMillis();
        runner.start();

        assertTrue(p2Entered.await(5, TimeUnit.SECONDS),
                "p2 必须进入 getComments，父线程才会卡在 join");
        runner.interrupt();

        runner.join(10_000); // 远超全局预算 500ms
        long elapsed = System.currentTimeMillis() - start;
        assertFalse(runner.isAlive(), "父线程应返回，不能 hang");

        assertThat(resultRef.get()).isEmpty();
        verify(valueOps, never()).set(anyString(), anyString(), any(Expiration.class));
        // 关键：若回退成 per-worker join(5s)，p2 持续阻塞会让 elapsed >= 5s。
        // 全局预算下应明显小于 per-worker 的最坏情况。
        assertThat(elapsed)
                .as("中断清理应受全局预算（500ms）约束，不是 per-worker 线性累加")
                .isLessThan(3_000L);
    }

    private static GubaPost post(String postId, int readCount) {
        GubaPost post = new GubaPost();
        post.setPostId(postId);
        post.setReadCount(readCount);
        return post;
    }

    /** SentimentDataService 构造里硬编码 new GubaService()，反射替换为快速 mock。 */
    private static void injectMockGubaService(SentimentDataService service, GubaPost post, List<GubaComment> comments)
            throws Exception {
        GubaService guba = mock(GubaService.class);
        when(guba.getPostList(anyString(), anyInt(), anyInt())).thenReturn(List.of(post));
        when(guba.getComments(anyString(), anyInt(), anyInt())).thenReturn(comments);
        injectMockGubaService(service, guba);
    }

    private static void injectMockGubaService(SentimentDataService service, GubaService guba) throws Exception {
        Field f = SentimentDataService.class.getDeclaredField("gubaService");
        f.setAccessible(true);
        f.set(service, guba);
    }
}
