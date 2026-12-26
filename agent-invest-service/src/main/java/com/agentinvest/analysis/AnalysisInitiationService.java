package com.agentinvest.analysis;

import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.debate.DebateConfig;
import com.agentinvest.agent.application.AgentOrchestrator;
import com.agentinvest.agent.application.AnalysisExecutionContract;
import com.agentinvest.analysis.AnalysisAdmissionService;
import com.agentinvest.analysis.AnalysisSessionDomainService;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.IdGenerator;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.watchlist.WatchlistDomainService;
import com.agentinvest.watchlist.entity.WatchlistStock;
import com.stock.crawler.model.StockQuote;
import com.agentinvest.strategy.StrategyDomainService;
import com.agentinvest.strategy.StrategyMcpBindings;
import com.agentinvest.strategy.entity.Strategy;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.List;
import java.util.Map;


@Slf4j
@org.springframework.stereotype.Service
@lombok.RequiredArgsConstructor
public class AnalysisInitiationService {
    private final AgentOrchestrator orchestrator;
    private final AnalysisSessionDomainService analysisSessionService;
    private final StrategyDomainService strategyService;
    private final MarketDataService marketDataService;
    private final WatchlistDomainService watchlistDomainService;
    private final AnalysisAdmissionService admissionService;
    private final AnalysisTicketService tickets;

    public record Command(String stockCode, String query, Long strategyId, List<String> targetRoles) {}
    public record Initiation(String meetingId, String ticket, String analysisMode, int debaterCount,
                             Map<String, String> debaterLabels) {}

    public Initiation initiate(Long userId, Command command) {
        List<String> requestedRoles;
        try {
            requestedRoles = AnalysisExecutionContract.normalizeTargetRoles("PIPELINE", command.targetRoles());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ResultCode.BAD_REQUEST, ex.getMessage());
        }
        // 获取策略
        Strategy strategy = null;
        if (command.strategyId() != null) {
            strategy = strategyService.getUserStrategyById(command.strategyId());
        }
        if (strategy == null) {
            strategy = strategyService.getDefaultStrategy();
        }

        String analysisMode = strategy != null ? strategy.getAnalysisMode() : "PIPELINE";
        try {
            AnalysisExecutionContract.normalizeTargetRoles(analysisMode, requestedRoles);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ResultCode.BAD_REQUEST, ex.getMessage());
        }
        StrategyMcpBindings mcpBindings = StrategyMcpBindings.from(strategy);
        DebateConfig debateConfig = "DEBATE".equals(analysisMode)
                ? strategyService.resolveDebateConfig(strategy) : null;
        // 请求范围与策略配置通过校验后才扣次。
        admissionService.admit(userId);

        StockQuote quote = marketDataService.getQuote(command.stockCode());
        String stockName = quote != null ? quote.getName() : "";

        // 生成会话 ID 和 ticket
        String sessionId = IdGenerator.meetingId();
        String ticket = IdGenerator.ticket();

        // 构建分析上下文
        AnalysisContext.AnalysisContextBuilder contextBuilder = AnalysisContext.builder()
                .sessionId(sessionId)
                .traceId(IdGenerator.traceId())
                .stockCode(command.stockCode())
                .stockName(stockName)
                .userQuery(command.query())
                .strategyId(strategy != null ? strategy.getId() : null)
                .analysisMode(strategy != null ? strategy.getAnalysisMode() : "PIPELINE")
                .debateConfig(debateConfig)
                .mcpServerIds(mcpBindings.serverIds())
                .roleMcpServerIds(mcpBindings.roleServerIds())
                .searchProvider(strategy != null ? strategy.getSearchProvider() : "BOCHA")
                .targetRoles(requestedRoles)
                .userId(userId);

        enrichPosition(contextBuilder, userId, command.stockCode(), quote);

        AnalysisContext context = contextBuilder.build();

        // 先持久化，再注册运行时会话，避免落库失败留下无法回收的 CREATED 内存会话
        analysisSessionService.createSession(context);
        orchestrator.createSession(context);

        // 存储 ticket（30秒有效）
        tickets.saveTicket(ticket, sessionId, Duration.ofSeconds(30));

        log.info("analysis_initiated userId={} sessionId={} stockCode={}", userId, sessionId, command.stockCode());

        String resolvedAnalysisMode = context.getAnalysisMode();
        int debaterCount = 0;
        Map<String, String> debaterLabels = null;
        if ("DEBATE".equals(resolvedAnalysisMode)) {
            debaterCount = debateConfig.debaterModels().size();
            debaterLabels = resolveDebaterLabels(debateConfig);
        }

        return new Initiation(sessionId, ticket, resolvedAnalysisMode, debaterCount, debaterLabels);
    }

    private void enrichPosition(AnalysisContext.AnalysisContextBuilder builder, Long userId, String stockCode, StockQuote quote) {
        try {
            WatchlistStock ws = watchlistDomainService.findPositionWithCost(userId, stockCode);
            if (ws != null && ws.getCostPrice() != null) {
                builder.costPrice(ws.getCostPrice());
                builder.volume(ws.getVolume());
                BigDecimal pnl = null;
                if (quote != null && quote.getPrice() != null
                        && ws.getCostPrice().compareTo(BigDecimal.ZERO) > 0) {
                    pnl = quote.getPrice().subtract(ws.getCostPrice())
                            .multiply(BigDecimal.valueOf(100))
                            .divide(ws.getCostPrice(), 2, RoundingMode.HALF_UP);
                    builder.unrealizedPnlPercent(pnl);
                }
                log.info("position_enriched userId={} stockCode={} costPrice={} volume={} pnl={}%",
                        userId, stockCode, ws.getCostPrice(), ws.getVolume(), pnl);
            } else {
                log.info("position_not_found userId={} stockCode={} found={}", userId, stockCode, ws != null);
            }
        } catch (RuntimeException e) {
            log.warn("position_enrich_failed userId={} stockCode={} error={}", userId, stockCode, e.getMessage());
        }
    }

    private Map<String, String> resolveDebaterLabels(DebateConfig debateConfig) {
        if (debateConfig == null || debateConfig.debaterModels() == null) {
            return null;
        }
        Map<String, String> labels = new java.util.LinkedHashMap<>();
        int slotIndex = 1;
        for (Map<String, Object> model : debateConfig.debaterModels()) {
            String providerId = String.valueOf(model.get("providerId"));
            Object rawLabel = model.get("label");
            String label = rawLabel instanceof String value && !value.isBlank()
                    ? value
                    : providerId;
            labels.put("DEBATER_" + slotIndex, label);
            slotIndex++;
        }
        return labels.isEmpty() ? null : labels;
    }

}
