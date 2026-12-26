package com.agentinvest.tool;

import com.agentinvest.agent.core.tool.AgentToolBinding;
import com.agentinvest.agent.core.tool.AgentToolIds;
import com.agentinvest.finance.FinancialDataService;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.stock.crawler.model.FinancialIndicator;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
@AgentToolBinding(AgentToolIds.FINANCIAL_INDICATOR)
public class FinancialIndicatorTool {

    private final FinancialDataService financialDataService;

    @Tool(name = "get_financial_indicators",
          description = "查询指定股票的主要财务指标，包含营收、净利润、毛利率、ROE、EPS、资产负债率等，按报告期降序排列，数据有4小时缓存。输入股票代码（如600519）")
    public ToolResultBlock getFinancialIndicators(
            @ToolParam(name = "stockCode", description = "股票代码，支持纯代码（如600519）或带前缀（如sh600519、sz000001）") String stockCode,
            @ToolParam(name = "count", description = "返回最近几个报告期，范围 1~8，默认 4") int count) {

        if (stockCode == null || stockCode.isBlank()) {
            return AgentToolResult.error("错误：股票代码不能为空");
        }
        if (!AgentToolInput.isValidStockCode(stockCode)) {
            return AgentToolResult.error("错误：股票代码格式无效，请使用 6 位代码或 sh/sz 前缀");
        }

        String normalizedCode = StockCodeNormalizer.stripExchangePrefix(stockCode);
        int safeCount = count <= 0 ? 4 : count;
        if (safeCount > 8) {
            return AgentToolResult.error("错误：报告期数量范围为 1~8");
        }

        log.debug("financial_indicator_tool_call stockCode={} count={}", normalizedCode, safeCount);

        try {
            List<FinancialIndicator> indicators =
                    financialDataService.getFinancialIndicators(normalizedCode, safeCount);

            if (indicators == null || indicators.isEmpty()) {
                return AgentToolResult.success("暂无 " + stockCode + " 的财务指标数据");
            }

            return AgentToolResult.success(ToolOutputSecurity.wrapUntrusted(
                    "financial-indicators",
                    financialDataService.formatFinancialIndicators(stockCode, indicators)));
        } catch (RuntimeException ex) {
            log.warn("financial_indicator_tool_failed stockCode={} errorType={}",
                    normalizedCode, ex.getClass().getSimpleName());
            return AgentToolResult.error("财务指标查询失败，请稍后重试");
        }
    }
}
