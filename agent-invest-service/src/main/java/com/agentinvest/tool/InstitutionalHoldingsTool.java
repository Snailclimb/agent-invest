package com.agentinvest.tool;

import com.agentinvest.agent.core.tool.AgentToolBinding;
import com.agentinvest.agent.core.tool.AgentToolIds;
import com.agentinvest.finance.FinancialDataService;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.stock.crawler.model.ShareholderConcentration;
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
@AgentToolBinding(AgentToolIds.INSTITUTIONAL_HOLDINGS)
public class InstitutionalHoldingsTool {

    private final FinancialDataService financialDataService;

    @Tool(name = "get_shareholder_concentration",
          description = "查询指定股票的股东集中度变动，包含股东户数变化、户均持股数量和金额、筹码集中度，按报告期降序排列，数据有6小时缓存。输入股票代码（如600519）")
    public ToolResultBlock getShareholderConcentration(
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

        log.debug("shareholder_concentration_tool_call stockCode={} count={}", normalizedCode, safeCount);

        try {
            List<ShareholderConcentration> data =
                    financialDataService.getShareholderConcentration(normalizedCode, safeCount);

            if (data == null || data.isEmpty()) {
                return AgentToolResult.success("暂无 " + stockCode + " 的股东集中度数据");
            }

            return AgentToolResult.success(ToolOutputSecurity.wrapUntrusted(
                    "shareholder-data",
                    financialDataService.formatShareholderConcentration(data)));
        } catch (RuntimeException ex) {
            log.warn("shareholder_concentration_tool_failed stockCode={} errorType={}",
                    normalizedCode, ex.getClass().getSimpleName());
            return AgentToolResult.error("股东集中度查询失败，请稍后重试");
        }
    }
}
