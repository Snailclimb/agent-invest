package com.agentinvest.market;

import com.agentinvest.market.infrastructure.RedisLeaseService;
import com.agentinvest.market.infrastructure.RedisTokenBucketService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stock.crawler.model.MarketNewsItem;
import com.stock.crawler.model.StockRankItem;
import com.stock.crawler.service.HotTrendService;
import com.stock.crawler.service.LongHuBangService;
import com.stock.crawler.service.MarketNewsRateLimitException;
import com.stock.crawler.service.StockRankService;
import com.stock.crawler.service.MarketNewsSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.core.RedisTemplate;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class MarketNewsServiceTest {
    @Test
    @SuppressWarnings("unchecked")
    void requestResultsCannotRewriteNewsOrNestedBoardsInSharedCache() {
        var crawler = mock(com.stock.crawler.service.MarketNewsService.class);
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        org.springframework.data.redis.core.ValueOperations<String, Object> values =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        var now = java.time.Instant.parse("2026-10-06T02:00:00Z");
        var snapshot = new MarketNewsService.MarketNewsSnapshot(now,
                List.of(MarketNewsItem.builder().title("original news").source("test").build()),
                List.of(com.stock.crawler.model.MarketHotBoard.builder().boardId("test")
                        .items(List.of(com.stock.crawler.model.MarketHotItem.builder()
                                .title("original hot item").build())).build()));
        when(values.get(MarketNewsService.CACHE_KEY)).thenReturn(snapshot);
        var service = new MarketNewsService(mock(LongHuBangService.class), mock(StockRankService.class),
                mock(HotTrendService.class), redis, new ObjectMapper(), mock(RedisLeaseService.class),
                mock(RedisTokenBucketService.class), null, crawler, null,
                java.time.Clock.fixed(now, java.time.ZoneOffset.UTC));
        service.initialize();

        service.listHotNews(null, 4).getFirst().setTitle("changed news");
        service.getOverviewSnapshot(4).items().getFirst().setTitle("changed overview");
        service.listHotBoards(4).getFirst().getItems().getFirst().setTitle("changed board item");

        assertThat(service.listHotNews(null, 4).getFirst().getTitle()).isEqualTo("original news");
        assertThat(service.getOverviewSnapshot(4).items().getFirst().getTitle()).isEqualTo("original news");
        assertThat(service.getOverviewSnapshot(4).status()).isEqualTo("READY");
        assertThat(service.getOverviewSnapshot(4).asOf()).isEqualTo(now);
        assertThat(service.listHotBoards(4).getFirst().getItems().getFirst().getTitle())
                .isEqualTo("original hot item");
        org.mockito.Mockito.verifyNoInteractions(crawler);
    }


    @Test
    @SuppressWarnings("unchecked")
    void requestPathReturnsSnapshotWithoutCallingCrawler() throws Exception {
        com.stock.crawler.service.MarketNewsService crawler =
                mock(com.stock.crawler.service.MarketNewsService.class);
        LongHuBangService longHuBangService = mock(LongHuBangService.class);
        StockRankService stockRankService = mock(StockRankService.class);
        HotTrendService hotTrendService = mock(HotTrendService.class);
        MarketNewsService service = new MarketNewsService(
                longHuBangService,
                stockRankService,
                hotTrendService,
                mock(RedisTemplate.class),
                new ObjectMapper(),
                mock(RedisLeaseService.class),
                mock(RedisTokenBucketService.class),
                crawler);

        assertThat(service.listHotNews(null, 4)).isEmpty();
        assertThat(service.listHotBoards(4)).isEmpty();
        assertThat(service.getOverviewSnapshot(4).status()).isEqualTo("UNAVAILABLE");
        verify(crawler, never()).listHotNews(null, 4);
        verify(crawler, never()).listHotBoards(4);
        verify(crawler, never()).refreshHotNewsCache();
        verify(longHuBangService, never()).getLongHuBangList();
        verify(stockRankService, never()).getTopN(4);
        verify(hotTrendService, never()).getHotTrend(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void refreshesAndRetainsEachNewsSourceIndependently() throws Exception {
        com.stock.crawler.service.MarketNewsService crawler =
                mock(com.stock.crawler.service.MarketNewsService.class);
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        org.springframework.data.redis.core.ValueOperations<String, Object> valueOperations =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        RedisLeaseService.Lease lease = mock(RedisLeaseService.Lease.class);
        when(leaseService.tryAcquire(
                "lease:market:news:refresh", java.time.Duration.ofMinutes(4)))
                .thenReturn(java.util.Optional.of(lease));
        RedisTokenBucketService tokenBucketService = mock(RedisTokenBucketService.class);
        when(tokenBucketService.tryAcquire(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(java.time.Duration.class),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(true);
        for (MarketNewsSource source : MarketNewsSource.values()) {
            List<MarketNewsItem> items = List.of(MarketNewsItem.builder()
                    .title(source.name())
                    .source(source.name())
                    .build());
            when(crawler.fetchNews(source, 50)).thenReturn(items, List.of());
        }
        StockRankService stockRankService = mock(StockRankService.class);
        StockRankItem rankItem = new StockRankItem();
        rankItem.setRank(1);
        rankItem.setStockName("测试股票");
        rankItem.setStockCode("SH600000");
        when(stockRankService.getTopN(50)).thenReturn(
                List.of(rankItem),
                List.of());
        MarketNewsService service = new MarketNewsService(
                mock(LongHuBangService.class),
                stockRankService,
                mock(HotTrendService.class),
                redisTemplate,
                new ObjectMapper(),
                leaseService,
                tokenBucketService,
                crawler);

        service.refreshHotNewsCache();
        service.refreshHotNewsCache();

        assertThat(service.listHotNews(null, 4)).hasSize(3);
        assertThat(service.listHotBoards(4))
                .anySatisfy(board -> assertThat(board.getBoardId()).isEqualTo("stockrank"));
        for (MarketNewsSource source : MarketNewsSource.values()) {
            verify(crawler, org.mockito.Mockito.times(2)).fetchNews(source, 50);
        }
        verify(crawler, never()).refreshHotNewsCache();
        verify(valueOperations).set(
                org.mockito.ArgumentMatchers.eq("market:news:latest"),
                org.mockito.ArgumentMatchers.any(MarketNewsService.MarketNewsSnapshot.class),
                org.mockito.ArgumentMatchers.eq(java.time.Duration.ofHours(24)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void riskControlCooldownKeepsOtherSourcesWithoutLoggingStack(CapturedOutput output) {
        com.stock.crawler.service.MarketNewsService crawler =
                mock(com.stock.crawler.service.MarketNewsService.class);
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        org.springframework.data.redis.core.ValueOperations<String, Object> valueOperations =
                mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        RedisLeaseService leaseService = mock(RedisLeaseService.class);
        RedisLeaseService.Lease lease = mock(RedisLeaseService.Lease.class);
        when(leaseService.tryAcquire(
                "lease:market:news:refresh", Duration.ofMinutes(4)))
                .thenReturn(java.util.Optional.of(lease));
        RedisTokenBucketService tokenBucketService = mock(RedisTokenBucketService.class);
        when(tokenBucketService.tryAcquire(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(Duration.class),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(true, true, true, false);
        MarketNewsRateLimitException riskControl = new MarketNewsRateLimitException(
                new com.stock.crawler.exception.ProviderRateLimitException(
                        "finance.pae.baidu.com", Duration.ofMinutes(30)));
        when(crawler.fetchNews(MarketNewsSource.EASTMONEY_724, 50))
                .thenReturn(List.of(newsItem("eastmoney")));
        when(crawler.fetchNews(MarketNewsSource.CLS, 50))
                .thenReturn(List.of(newsItem("cls")));
        when(crawler.fetchNews(MarketNewsSource.BAIDU_EXPRESS, 50))
                .thenThrow(riskControl);
        when(tokenBucketService.suspendIfRateLimited("baidu", riskControl)).thenReturn(true);
        MarketNewsService service = new MarketNewsService(
                mock(LongHuBangService.class),
                mock(StockRankService.class),
                mock(HotTrendService.class),
                redisTemplate,
                new ObjectMapper(),
                leaseService,
                tokenBucketService,
                crawler);
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        service.setMeterRegistry(meterRegistry);
        var observations = new com.agentinvest.common.monitor.RuntimeObservations(meterRegistry, 15, 20);
        service.setObservations(observations);

        service.refreshHotNewsCache();
        assertThat(observations.snapshot().stream().filter(item -> item.id().equals("NEWS_BAIDU"))
                .findFirst().orElseThrow().counts().get(com.agentinvest.common.monitor.RuntimeObservations.Outcome.RATE_LIMITED)).isEqualTo(1L);

        assertThat(service.listHotNews(null, 4)).hasSize(2);
        assertThat(meterRegistry.get("agentinvest.market.upstream.calls")
                .tag("provider", "baidu")
                .tag("operation", "news")
                .tag("outcome", "rate_limited")
                .counter()
                .count()).isEqualTo(1.0d);
        assertThat(output).contains(
                "market_news_provider_cooldown source=BAIDU_EXPRESS provider=baidu");
        assertThat(output).doesNotContain("MarketNewsRateLimitException");
        verify(tokenBucketService).suspendIfRateLimited("baidu", riskControl);
    }

    private MarketNewsItem newsItem(String source) {
        return MarketNewsItem.builder().title(source).source(source).build();
    }
}
