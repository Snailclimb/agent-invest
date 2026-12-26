package com.agentinvest.tool;

import com.agentinvest.agent.core.tool.AgentToolBinding;
import com.agentinvest.agent.core.tool.AgentToolIds;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.TechnicalIndicatorResult;
import com.stock.crawler.model.TechnicalIndicators;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * 技术指标查询工具
 *
 * 供 AgentScope ReActAgent 调用，计算并返回股票技术指标：
 * 均线（MA5/MA10/MA20/MA60）、MACD、RSI、布林带。
 * 底层复用 MarketDataService 和 TechnicalIndicatorService。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@AgentToolBinding(AgentToolIds.TECHNICAL_INDICATOR)
public class TechnicalIndicatorTool {

    private final MarketDataService marketDataService;

    /**
     * 查询股票技术指标
     *
     * @param stockCode 股票代码
     * @param days      计算指标所用 K 线天数（最大 250，建议 60~120）
     * @return 格式化技术指标文本
     */
    @Tool(name = "get_technical_indicators",
          description = "计算股票技术指标，包括均线（MA5/10/20/60）、MACD、RSI（6/12/24）、布林带，并给出趋势信号")
    public ToolResultBlock getTechnicalIndicators(
            @ToolParam(name = "stockCode", description = "股票代码，支持纯代码（如600519）或带前缀（如sh600519、sz000001）") String stockCode,
            @ToolParam(name = "days", description = "用于计算指标的日 K 数量，范围 60~250，默认 60") int days) {

        if (stockCode == null || stockCode.isBlank()) {
            return AgentToolResult.error("错误：股票代码不能为空");
        }
        if (!AgentToolInput.isValidStockCode(stockCode)) {
            return AgentToolResult.error("错误：股票代码格式无效，请使用 6 位代码或 sh/sz 前缀");
        }

        int safeDays = days <= 0 ? 60 : days;
        if (safeDays < MarketDataService.REQUIRED_TECHNICAL_INDICATOR_BARS || safeDays > 250) {
            return AgentToolResult.error("错误：技术指标日 K 数量范围为 60~250");
        }

        log.debug("technical_indicator_tool_call stockCode={} days={}", stockCode, safeDays);

        try {
            TechnicalIndicatorResult result =
                    marketDataService.getTechnicalIndicatorResult(stockCode.trim(), safeDays);
            return switch (result.status()) {
                case SUCCESS -> AgentToolResult.success(formatIndicators(stockCode, result));
                case NO_DATA -> AgentToolResult.success(
                        "未能获取 " + stockCode + " 的日 K 数据，暂时无法计算技术指标");
                case INSUFFICIENT_DATA -> AgentToolResult.success(String.format(
                        "技术指标样本不足：实际 %d 根日 K，至少需要 %d 根；未生成指标结论。",
                        result.actualBars(),
                        result.requiredBars()));
                case CALCULATION_FAILED -> AgentToolResult.error(
                        "技术指标计算失败，请稍后重试");
            };
        } catch (RuntimeException ex) {
            log.warn("technical_indicator_tool_failed stockCode={} errorType={}",
                    stockCode, ex.getClass().getSimpleName());
            return AgentToolResult.error("技术指标计算失败，请稍后重试");
        }
    }

    private String formatIndicators(String stockCode, TechnicalIndicatorResult result) {
        TechnicalIndicators ind = result.indicators();
        StringBuilder sb = new StringBuilder();

        if (result.stale()) {
            sb.append(String.format(
                    "> ⚠️ 当前数据源不可用，指标基于降级缓存计算；数据日期：%s，来源：%s。\n\n",
                    result.asOf() == null ? "未知" : result.asOf(),
                    result.source()));
        }

        // 检查 K 线数据时效性
        if (ind.getDate() != null) {
            java.time.Duration age = java.time.Duration.between(
                    ind.getDate().atStartOfDay(), java.time.LocalDateTime.now());
            if (age.toDays() >= 7) {
                sb.append(String.format("> ⚠️ **注意：技术指标基于 %s 的 K 线数据计算（约 %d 天前），可能无法反映近期走势。**\n\n",
                        ind.getDate().toString(), age.toDays()));
            }
        }

        sb.append(String.format("## %s 技术指标\n", stockCode));

        if (ind.getDate() != null) {
            sb.append(String.format("*数据日期: %s*\n\n", ind.getDate()));
        }

        // 均线系统
        sb.append("### 均线系统（MA）\n");
        appendIndicator(sb, "MA5", ind.getMa5());
        appendIndicator(sb, "MA10", ind.getMa10());
        appendIndicator(sb, "MA20", ind.getMa20());
        appendIndicator(sb, "MA60", ind.getMa60());

        // MACD
        sb.append("\n### MACD\n");
        appendIndicator(sb, "DIF", ind.getMacdDif());
        appendIndicator(sb, "DEA", ind.getMacdDea());
        appendIndicator(sb, "MACD柱（Histogram）", ind.getMacdHistogram());
        if (ind.getMacdSignal() != null) {
            sb.append(String.format("- **MACD信号**: %s\n", ind.getMacdSignal()));
        }

        // RSI
        sb.append("\n### RSI（相对强弱指数）\n");
        appendIndicator(sb, "RSI6", ind.getRsi6());
        appendIndicator(sb, "RSI12", ind.getRsi12());
        appendIndicator(sb, "RSI24", ind.getRsi24());
        if (ind.getRsiSignal() != null) {
            sb.append(String.format("- **RSI信号**: %s\n", ind.getRsiSignal()));
        }

        // 布林带
        sb.append("\n### 布林带（BOLL）\n");
        appendIndicator(sb, "上轨", ind.getBollUpper());
        appendIndicator(sb, "中轨", ind.getBollMiddle());
        appendIndicator(sb, "下轨", ind.getBollLower());

        // 成交量均线
        sb.append("\n### 成交量均线（单位：" + ind.getVolumeUnit() + "；UNKNOWN 表示未核验）\n");
        sb.append("价格口径：" + ind.getAdjustment() + "；未知单位的成交量均值不输出。\n");
        appendIndicator(sb, "量MA5", ind.getVolumeMa5());
        appendIndicator(sb, "量MA10", ind.getVolumeMa10());

        // 综合趋势
        if (ind.getTrend() != null) {
            sb.append(String.format("\n### 综合趋势判断\n**%s**\n", ind.getTrend()));
        }

        return sb.toString();
    }

    private void appendIndicator(StringBuilder sb, String name, BigDecimal value) {
        if (value != null) {
            sb.append(String.format("- **%s**: %.4f\n", name, value));
        }
    }
}
