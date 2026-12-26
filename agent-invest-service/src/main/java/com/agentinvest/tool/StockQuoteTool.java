package com.agentinvest.tool;

import com.agentinvest.agent.core.tool.AgentToolBinding;
import com.agentinvest.agent.core.tool.AgentToolIds;

import com.agentinvest.market.MarketDataService;
import com.stock.crawler.model.StockQuote;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 股票实时行情查询工具
 *
 * 供 AgentScope ReActAgent 调用，获取股票当前价格、涨跌幅、成交量等实时数据。
 * 底层复用 MarketDataService，具备 Redis 缓存和多数据源降级能力。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@AgentToolBinding(AgentToolIds.STOCK_QUOTE)
public class StockQuoteTool {

    private final MarketDataService marketDataService;

    /**
     * 查询股票实时行情
     *
     * @param stockCode 股票代码（如 600519、sh600519、sz000001）
     * @return 格式化行情文本，包含最新价、涨跌幅、成交量、市盈率等
     */
    @Tool(name = "get_stock_quote", strict = true, description = "查询股票实时行情，输入股票代码，返回最新价、涨跌幅、成交量、市盈率等关键数据")
    public ToolResultBlock getQuote(
            @ToolParam(name = "stockCode", description = "股票代码，支持纯代码（如600519）或带前缀（如sh600519、sz000001）") String stockCode) {

        if (stockCode == null || stockCode.isBlank()) {
            return AgentToolResult.error("错误：股票代码不能为空");
        }
        if (!AgentToolInput.isValidStockCode(stockCode)) {
            return AgentToolResult.error("错误：股票代码格式无效，请使用 6 位代码或 sh/sz 前缀");
        }

        log.debug("stock_quote_tool_call stockCode={}", stockCode);

        try {
            StockQuote quote = marketDataService.getQuote(stockCode.trim());
            if (quote == null) {
                return AgentToolResult.success("未能获取 " + stockCode + " 的行情数据，请检查股票代码是否正确");
            }
            log.debug("stock_quote_tool_result stockCode={} quote={}", stockCode, quote);

            return AgentToolResult.success(formatQuote(quote));
        } catch (RuntimeException ex) {
            log.warn("stock_quote_tool_failed stockCode={} errorType={}",
                    stockCode, ex.getClass().getSimpleName());
            return AgentToolResult.error("行情查询失败，请稍后重试");
        }
    }

    private String formatQuote(StockQuote quote) {
        StringBuilder sb = new StringBuilder();

        // 检查数据时效性，提醒 Agent 注意
        if (quote.getTime() != null) {
            java.time.Duration age = java.time.Duration.between(quote.getTime(), java.time.LocalDateTime.now());
            if (age.toHours() >= 1) {
                sb.append(String.format("> ⚠️ **注意：以下行情数据非实时数据，更新于 %s（约 %d 小时前），仅供参考。**\n\n",
                        quote.getTime().toString(), age.toHours()));
            }
        }

        sb.append("## 股票行情\n");
        sb.append(String.format("- **股票**: %s（%s）\n",
                quote.getName() != null ? quote.getName() : "未知",
                quote.getCode() != null ? quote.getCode() : ""));

        if (quote.getPrice() != null) {
            sb.append(String.format("- **最新价**: %.2f 元\n", quote.getPrice()));
        }
        if (quote.getChangePercent() != null) {
            String sign = quote.getChangePercent().compareTo(java.math.BigDecimal.ZERO) >= 0 ? "+" : "";
            sb.append(String.format("- **涨跌幅**: %s%.2f%%\n", sign, quote.getChangePercent()));
        }
        if (quote.getChange() != null) {
            sb.append(String.format("- **涨跌额**: %.2f 元\n", quote.getChange()));
        }
        if (quote.getOpen() != null) {
            sb.append(String.format("- **今开**: %.2f | ", quote.getOpen()));
        }
        if (quote.getHigh() != null && quote.getLow() != null) {
            sb.append(String.format("**最高**: %.2f | **最低**: %.2f\n", quote.getHigh(), quote.getLow()));
        }
        if (quote.getPreClose() != null) {
            sb.append(String.format("- **昨收**: %.2f 元\n", quote.getPreClose()));
        }
        if (quote.getVolume() != null) {
            sb.append(String.format("- **成交量**: %d 股\n", quote.getVolume()));
        }
        if (quote.getAmount() != null) {
            sb.append(String.format("- **成交额**: %.2f 万元\n", quote.getAmount().doubleValue() / 10000));
        }
        if (quote.getTurnoverRate() != null) {
            sb.append(String.format("- **换手率**: %.2f%%\n", quote.getTurnoverRate()));
        }
        if (quote.getPe() != null) {
            sb.append(String.format("- **市盈率(PE)**: %.2f\n", quote.getPe()));
        }
        if (quote.getPb() != null) {
            sb.append(String.format("- **市净率(PB)**: %.2f\n", quote.getPb()));
        }
        if (quote.getMarketCap() != null) {
            sb.append(String.format("- **总市值**: %.2f 亿元\n", quote.getMarketCap().doubleValue() / 100000000));
        }
        if (quote.getTime() != null) {
            sb.append(String.format("- **更新时间**: %s\n", quote.getTime()));
        }
        return sb.toString();
    }
}
