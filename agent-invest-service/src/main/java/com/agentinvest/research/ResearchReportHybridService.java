package com.agentinvest.research;

import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.research.model.HybridResearchResult;
import com.agentinvest.research.model.ResearchItem;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class ResearchReportHybridService {

    private final ResearchDataFetcher dataFetcher;
    private final ResearchCacheManager cacheManager;
    private final ResearchFreshnessCalculator freshnessCalculator;

    private final Map<String, TrackedStockInfo> trackedStocks = new ConcurrentHashMap<>();

    @Value("${app.research.hybrid.tracked-stock-ttl-hours:8}")
    private Integer trackedStockTtlHours;

    public HybridResearchResult loadHybridResearch(AnalysisContext context) {
        String stockCode = context.getStockCode();
        registerTrackedStock(stockCode);
        List<ResearchItem> cached = cacheManager.loadRecent(stockCode);
        if (!cacheManager.isCacheUsable(cached)) {
            cached = refreshFromFixedSource(context);
        }
        if (!cacheManager.isCacheUsable(cached)) {
            cached = refreshFromWeb(context);
        }
        HybridResearchResult result = freshnessCalculator.buildResult(cached);
        result.setFinancialData(loadFinancialData(context));
        return result;
    }

    private List<ResearchItem> refreshFromFixedSource(AnalysisContext context) {
        List<ResearchItem> items = dataFetcher.fetchFromFixedSource(context);
        cacheManager.persistBatch(context.getStockCode(), context.getStockName(), items);
        return cacheManager.loadRecent(context.getStockCode());
    }

    private List<ResearchItem> refreshFromWeb(AnalysisContext context) {
        List<ResearchItem> items = dataFetcher.fetchFromWeb(context);
        cacheManager.persistBatch(context.getStockCode(), context.getStockName(), items);
        return cacheManager.loadRecent(context.getStockCode());
    }

    @Scheduled(scheduler = "batchTaskScheduler", fixedDelayString = "${app.research.hybrid.refresh-ms:900000}",
            initialDelayString = "${app.research.hybrid.refresh-initial-ms:120000}")
    public void refreshTrackedStocks() {
        if (trackedStocks.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        List<String> expired = new ArrayList<>();
        for (Map.Entry<String, TrackedStockInfo> entry : trackedStocks.entrySet()) {
            String stockCode = entry.getKey();
            TrackedStockInfo info = entry.getValue();
            if (info.seenAt().plusHours(trackedStockTtlHours).isBefore(now)) {
                expired.add(stockCode);
                continue;
            }
            try {
                List<ResearchItem> current = cacheManager.loadRecent(stockCode, cacheManager.getMinItems());
                if (!cacheManager.isCacheUsable(current)) {
                    AnalysisContext context = AnalysisContext.builder()
                            .stockCode(stockCode)
                            .stockName(info.stockName())
                            .build();
                    List<ResearchItem> items = dataFetcher.fetchFromFixedSource(context);
                    cacheManager.persistBatch(stockCode, info.stockName(), items);
                }
            } catch (RuntimeException ex) {
                log.warn("research_refresh_failed stockCode={} message={}", stockCode, ex.getMessage());
            }
        }
        expired.forEach(trackedStocks::remove);
    }

    private void registerTrackedStock(String stockCode) {
        if (stockCode == null || stockCode.isBlank()) {
            return;
        }
        trackedStocks.compute(stockCode, (k, v) ->
                new TrackedStockInfo(stockCode, null, LocalDateTime.now()));
    }

    private String loadFinancialData(AnalysisContext context) {
        return null;
    }

    private record TrackedStockInfo(String stockCode, String stockName, LocalDateTime seenAt) {}
}
