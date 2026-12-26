package com.agentinvest.sentiment;

import com.agentinvest.sentiment.model.SentimentPrefetchResult;
import com.agentinvest.sentiment.model.SentimentPrefetchResult.SourceStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.model.GubaPost;
import com.stock.crawler.model.ResearchReport;
import com.stock.crawler.service.GubaService;
import com.stock.crawler.service.ResearchReportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SentimentPrefetchTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final ResearchReportService research = mock(ResearchReportService.class);
    private final GubaService guba = mock(GubaService.class);
    private final SentimentDataConfig config = new SentimentDataConfig();
    private final ConcurrentHashMap<String, String> cache = new ConcurrentHashMap<>();
    private SentimentDataService service;

    @BeforeEach
    void setup() throws Exception {
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(inv -> cache.get(inv.getArgument(0)));
        doAnswer(inv -> { cache.put(inv.getArgument(0), inv.getArgument(1)); return null; })
                .when(values).set(anyString(), anyString(), any(Expiration.class));
        service = new SentimentDataService(redis, config, new ObjectMapper());
        ReflectionTestUtils.setField(service, "researchReportService", research);
        ReflectionTestUtils.setField(service, "gubaService", guba);
        when(research.getResearchReports(anyString(), anyInt(), anyInt())).thenReturn(reports(List.of()));
        when(guba.getPostList(anyString(), anyInt(), anyInt())).thenReturn(List.of());
    }

    @Test
    void legalEmptyResultsAreSuccessfulAndNextPrefetchUsesOwnCache() throws Exception {
        var first = service.prefetchData("600519");
        assertThat(first).isEqualTo(new SentimentPrefetchResult(SourceStatus.FETCHED, SourceStatus.FETCHED));
        assertThat(service.isCacheFresh("600519")).isTrue();
        assertThat(service.prefetchData("600519"))
                .isEqualTo(new SentimentPrefetchResult(SourceStatus.CACHED, SourceStatus.CACHED));
        verify(research).getResearchReports(anyString(), anyInt(), anyInt());
        verify(guba).getPostList(anyString(), anyInt(), anyInt());
    }

    @Test
    void prefixedPrewarmAndBareAgentCodeReuseCacheWithoutMergingDifferentMarkets() throws Exception {
        service.prefetchData("sh601966");
        assertThat(service.isCacheFresh("601966")).isTrue();
        service.getResearchReports("601966");
        service.getGubaPosts("601966");
        verify(research).getResearchReports(anyString(), anyInt(), anyInt());
        verify(guba).getPostList(anyString(), anyInt(), anyInt());

        service.prefetchData("000001");
        assertThat(service.isCacheFresh("sz000001")).isTrue();
        assertThat(service.isCacheFresh("sh000001")).isFalse();
    }

    @Test
    void prewarmAndForegroundShareOneFairCommentPermitByDefault() throws Exception {
        var permits = (Semaphore) ReflectionTestUtils.getField(service, "commentPermits");
        assertThat(permits.isFair()).isTrue();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(guba.getPostList(anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
            var post = new GubaPost();
            post.setPostId(inv.getArgument(0, String.class));
            post.setReadCount(20000);
            return List.of(post);
        });
        when(guba.getComments(anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return List.of();
        });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var prewarm = executor.submit(() -> service.prefetchData("sh601966"));
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            var foreground = executor.submit(() -> service.getGubaPosts("600519"));
            try {
                await().atMost(Duration.ofSeconds(2)).until(permits::hasQueuedThreads);
                verify(guba, never()).getComments(eq("600519"), anyInt(), anyInt());
            } finally {
                release.countDown();
            }
            assertThat(prewarm.get(3, TimeUnit.SECONDS).guba()).isEqualTo(SourceStatus.FETCHED);
            assertThat(foreground.get(3, TimeUnit.SECONDS)).hasSize(1);
            verify(guba).getComments(eq("600519"), anyInt(), anyInt());
        }
    }

    @Test
    void sourceFailuresAreCollectedAndForegroundCanFetchAgain() throws Exception {
        when(research.getResearchReports(anyString(), anyInt(), anyInt()))
                .thenThrow(new IOException("provider unavailable")).thenReturn(reports(List.of(new ResearchReport())));
        var result = service.prefetchData("600519");
        assertThat(result.research()).isEqualTo(SourceStatus.FAILED);
        assertThat(result.guba()).isEqualTo(SourceStatus.FETCHED);
        assertThat(result.outcome()).isEqualTo(SentimentPrefetchResult.Outcome.PARTIAL);
        assertThat(cache).doesNotContainKey("sentiment:research:600519");
        assertThat(service.getResearchReports("600519")).hasSize(1);
    }

    @Test
    void bothSourcesThrowingDoesNotCountAsSuccess() throws Exception {
        when(research.getResearchReports(anyString(), anyInt(), anyInt())).thenThrow(new IOException("research"));
        when(guba.getPostList(anyString(), anyInt(), anyInt())).thenThrow(new IllegalStateException("guba"));
        assertThat(service.prefetchData("600519").outcome()).isEqualTo(SentimentPrefetchResult.Outcome.FAILED);
        assertThat(cache).isEmpty();
    }

    @Test
    void nullResponsesAreFailuresRatherThanLegalEmptyData() throws Exception {
        when(research.getResearchReports(anyString(), anyInt(), anyInt())).thenReturn(null);
        when(guba.getPostList(anyString(), anyInt(), anyInt())).thenReturn(null);
        assertThat(service.prefetchData("600519"))
                .isEqualTo(new SentimentPrefetchResult(SourceStatus.FAILED, SourceStatus.FAILED));
        assertThat(cache).isEmpty();
    }

    @Test
    void commentFailureIsPartialAndDoesNotCacheIncompleteGuba() throws Exception {
        GubaPost post = new GubaPost();
        post.setPostId("post-1");
        post.setReadCount(20000);
        when(guba.getPostList(anyString(), anyInt(), anyInt())).thenReturn(List.of(post));
        when(guba.getComments(anyString(), anyInt(), anyInt())).thenThrow(new IOException("comments unavailable"));
        var result = service.prefetchData("600519");
        assertThat(result.guba()).isEqualTo(SourceStatus.PARTIAL);
        assertThat(result.outcome()).isEqualTo(SentimentPrefetchResult.Outcome.PARTIAL);
        assertThat(cache).doesNotContainKey("sentiment:guba:posts:600519");
    }

    @Test
    void freshResearchDoesNotHideExpiredGubaEvenThoughBothKeysExist() throws Exception {
        cache.put("sentiment:research:600519", cacheJson(System.currentTimeMillis()));
        cache.put("sentiment:guba:posts:600519", cacheJson(System.currentTimeMillis() - Duration.ofHours(2).toMillis()));
        assertThat(service.isCacheFresh("600519")).isFalse();
        assertThat(service.prefetchData("600519"))
                .isEqualTo(new SentimentPrefetchResult(SourceStatus.CACHED, SourceStatus.FETCHED));
        verifyNoInteractions(research);
        verify(guba).getPostList(anyString(), anyInt(), anyInt());
    }

    @Test
    void malformedCacheAndRedisReadFailureStillAllowDemandFetch() throws Exception {
        cache.put("sentiment:research:600519", "malformed");
        assertThat(service.getResearchReports("600519")).isEmpty();
        when(values.get("sentiment:guba:posts:600519")).thenThrow(new IllegalStateException("redis read"));
        assertThat(service.getGubaPosts("600519")).isEmpty();
        verify(research).getResearchReports(anyString(), anyInt(), anyInt());
        verify(guba).getPostList(anyString(), anyInt(), anyInt());
    }

    @Test
    void cacheWriteFailureIsVisibleWhileForegroundStillGetsFetchedData() throws Exception {
        doThrow(new IllegalStateException("redis write")).when(values).set(anyString(), anyString(), any(Expiration.class));
        when(research.getResearchReports(anyString(), anyInt(), anyInt())).thenReturn(reports(List.of(new ResearchReport())));
        assertThat(service.prefetchData("600519"))
                .isEqualTo(new SentimentPrefetchResult(SourceStatus.CACHE_FAILED, SourceStatus.CACHE_FAILED));
        assertThat(service.getResearchReports("600519")).hasSize(1);
    }

    @Test
    void bothSourceTasksStartBeforeEitherCompletes() throws Exception {
        CountDownLatch entered = new CountDownLatch(2);
        when(research.getResearchReports(anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
            entered.countDown();
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            return reports(List.of());
        });
        when(guba.getPostList(anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
            entered.countDown();
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            return List.of();
        });
        assertThat(service.prefetchData("600519").outcome()).isEqualTo(SentimentPrefetchResult.Outcome.COMPLETED);
    }

    @Test
    void timeoutKeepsCompletedSourceAndLateUninterruptibleFetchDoesNotWriteCache() throws Exception {
        config.setPrefetchTimeout(Duration.ofMillis(400));
        CountDownLatch release = new CountDownLatch(1);
        var worker = new java.util.concurrent.atomic.AtomicReference<Thread>();
        when(research.getResearchReports(anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
            worker.set(Thread.currentThread());
            while (true) {
                try { release.await(); break; }
                catch (InterruptedException ignored) { /* 模拟忽略中断的上游 I/O */ }
            }
            return reports(List.of());
        });
        try {
            var result = service.prefetchData("600519");
            assertThat(result.research()).isEqualTo(SourceStatus.TIMED_OUT);
            assertThat(result.guba()).isEqualTo(SourceStatus.FETCHED);
        } finally {
            release.countDown();
        }
        await().atMost(Duration.ofSeconds(2)).until(() -> worker.get() != null && !worker.get().isAlive());
        verify(values, never()).set(eq("sentiment:research:600519"), anyString(), any(Expiration.class));
    }

    @Test
    void callerInterruptionIsRestoredAndUnfinishedSourcesAreCancelled() throws Exception {
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch stopped = new CountDownLatch(2);
        when(research.getResearchReports(anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
            entered.countDown();
            try { new CountDownLatch(1).await(); return null; }
            finally { stopped.countDown(); }
        });
        when(guba.getPostList(anyString(), anyInt(), anyInt())).thenAnswer(inv -> {
            entered.countDown();
            try { new CountDownLatch(1).await(); return null; }
            finally { stopped.countDown(); }
        });
        AtomicBoolean restored = new AtomicBoolean();
        var result = new java.util.concurrent.atomic.AtomicReference<SentimentPrefetchResult>();
        Thread parent = Thread.startVirtualThread(() -> {
            result.set(service.prefetchData("600519"));
            restored.set(Thread.currentThread().isInterrupted());
        });
        assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
        parent.interrupt();
        parent.join(3000);
        assertThat(parent.isAlive()).isFalse();
        assertThat(restored).isTrue();
        assertThat(result.get().outcome()).isEqualTo(SentimentPrefetchResult.Outcome.FAILED);
        assertThat(stopped.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(cache).isEmpty();
    }

    @Test
    void nonEmptyGubaAndLegacyCacheMetadataCanBeReused() throws Exception {
        cache.put("sentiment:research:600519", cacheJson(System.currentTimeMillis())
                .replace("}", ",\"ageMillis\":10,\"ageDescription\":\"旧展示值\"}"));
        var post = new GubaPost();
        post.setPostId("post-1");
        post.setReadCount(20000);
        when(guba.getPostList(anyString(), anyInt(), anyInt())).thenReturn(List.of(post));
        when(guba.getComments(anyString(), anyInt(), anyInt())).thenReturn(List.of());
        assertThat(service.prefetchData("600519"))
                .isEqualTo(new SentimentPrefetchResult(SourceStatus.CACHED, SourceStatus.FETCHED));
        assertThat(service.getGubaPosts("600519")).hasSize(1);
        verify(guba).getPostList(anyString(), anyInt(), anyInt());
        verifyNoInteractions(research);
    }

    @Test
    void alreadyInterruptedCallerDoesNotLaunchAnyWork() {
        try {
            Thread.currentThread().interrupt();
            assertThat(service.prefetchData("600519"))
                    .isEqualTo(new SentimentPrefetchResult(SourceStatus.INTERRUPTED, SourceStatus.INTERRUPTED));
            verifyNoInteractions(research, guba, values);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private String cacheJson(long time) {
        return "{\"data\":[],\"stockCode\":\"600519\",\"fetchedAt\":" + time + "}";
    }

    private ResearchReportService.ReportResponse reports(List<ResearchReport> data) {
        var response = new ResearchReportService.ReportResponse();
        response.setData(data);
        return response;
    }
}
