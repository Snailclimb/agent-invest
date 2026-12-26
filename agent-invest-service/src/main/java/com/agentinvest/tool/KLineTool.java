package com.agentinvest.tool;

import com.agentinvest.agent.core.tool.AgentToolBinding;
import com.agentinvest.agent.core.tool.AgentToolIds;

import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.kline.KLineQueryResult;
import com.stock.crawler.model.KLineData;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/**
 * K 线数据查询工具
 *
 * 供 AgentScope ReActAgent 调用，获取股票历史 K 线数据，支持日线、周线、月线。
 * 底层复用 MarketDataService，具备 Redis 缓存和多数据源降级能力。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@AgentToolBinding(AgentToolIds.KLINE)
public class KLineTool {

    private static final Set<String> SUPPORTED_PERIODS = Set.of("day", "week", "month");

    private final MarketDataService marketDataService;

    /**
     * 查询股票 K 线数据
     *
     * @param stockCode 股票代码
     * @param period    周期（day/week/month）
     * @param days      获取最近 N 根 K 线
     * @return 格式化 K 线数据文本
     */
    @Tool(name = "get_kline_data",
          description = "查询股票历史 K 线数据，支持日线/周线/月线，可指定 K 线根数，返回开盘、收盘、最高、最低、成交量等")
    public ToolResultBlock getKLineData(
            @ToolParam(name = "stockCode", description = "股票代码，支持纯代码（如600519）或带前缀（如sh600519、sz000001）") String stockCode,
            @ToolParam(name = "period", description = "K线周期：day（日线）、week（周线）、month（月线），默认 day") String period,
            @ToolParam(
                    name = "days",
                    description = "返回最近多少根 K 线：day 1~250、week 1~104、month 1~60，默认 30")
            int days) {

        if (stockCode == null || stockCode.isBlank()) {
            return AgentToolResult.error("错误：股票代码不能为空");
        }
        if (!AgentToolInput.isValidStockCode(stockCode)) {
            return AgentToolResult.error("错误：股票代码格式无效，请使用 6 位代码或 sh/sz 前缀");
        }

        String safePeriod = (period == null || period.isBlank()) ? "day" : period.trim().toLowerCase();
        if (!SUPPORTED_PERIODS.contains(safePeriod)) {
            return AgentToolResult.error("错误：K 线周期仅支持 day/week/month");
        }
        int safeDays = days <= 0 ? 30 : days;
        int maximumBars = maximumBars(safePeriod);
        if (safeDays > maximumBars) {
            return AgentToolResult.error(
                    "错误：" + safePeriod + " 周期最多查询 " + maximumBars + " 条 K 线");
        }

        log.debug("kline_tool_call stockCode={} period={} days={}", stockCode, safePeriod, safeDays);

        try {
            KLineQueryResult result =
                    marketDataService.getKLineDataResult(stockCode.trim(), safePeriod, safeDays);
            List<KLineData> klineList = result.data();
            if (klineList == null || klineList.isEmpty()) {
                return AgentToolResult.success(
                        "未能获取 " + stockCode + " 的 K 线数据，请检查股票代码是否正确");
            }

            String output = "> 价格口径：" + result.adjustment() + "；成交量单位：" + result.volumeUnit()
                    + "。UNKNOWN 表示未核验，不得据此推断复权或单位。\n\n"
                    + formatKLine(stockCode, safePeriod, klineList);
            if (result.stale()) {
                output = String.format(
                        "> ⚠️ 当前数据源不可用，以下内容来自降级缓存；数据日期：%s，来源：%s。\n\n%s",
                        result.asOf() == null ? "未知" : result.asOf(),
                        result.source(),
                        output);
            }
            return AgentToolResult.success(output);
        } catch (RuntimeException ex) {
            log.warn("kline_tool_failed stockCode={} errorType={}",
                    stockCode, ex.getClass().getSimpleName());
            return AgentToolResult.error("K 线查询失败，请稍后重试");
        }
    }

    private int maximumBars(String period) {
        return switch (period) {
            case "week" -> 104;
            case "month" -> 60;
            default -> 250;
        };
    }

    private String formatKLine(String stockCode, String period, List<KLineData> klineList) {
        StringBuilder sb = new StringBuilder();
        String periodName = switch (period) {
            case "week" -> "周线";
            case "month" -> "月线";
            default -> "日线";
        };

        sb.append(String.format("## %s K线数据（%s，最近 %d 条）\n\n", stockCode, periodName, klineList.size()));
        sb.append("| 日期 | 开盘 | 最高 | 最低 | 收盘 | 涨跌幅 | 成交量 |\n");
        sb.append("|------|------|------|------|------|--------|--------|\n");

        // 最多展示 20 条，避免输出过长
        int displayCount = Math.min(klineList.size(), 20);
        List<KLineData> displayList = klineList.subList(klineList.size() - displayCount, klineList.size());

        for (KLineData k : displayList) {
            String date = k.getDate() != null ? k.getDate().toString() : "-";
            String open = formatDecimal(k.getOpen());
            String high = formatDecimal(k.getHigh());
            String low = formatDecimal(k.getLow());
            String close = formatDecimal(k.getClose());
            String changePercent = k.getChangePercent() != null
                    ? String.format("%+.2f%%", k.getChangePercent())
                    : "-";
            String volume = k.getVolume() != null ? k.getVolume().toString() : "-";
            sb.append(String.format("| %s | %s | %s | %s | %s | %s | %s |\n",
                    date, open, high, low, close, changePercent, volume));
        }

        if (klineList.size() > 20) {
            sb.append(String.format("\n> 共 %d 条数据，仅展示最近 20 条\n", klineList.size()));
        }

        // 简要趋势分析
        if (klineList.size() >= 2) {
            KLineData first = klineList.getFirst();
            KLineData last = klineList.getLast();
            if (first.getClose() != null && last.getClose() != null
                    && first.getClose().compareTo(BigDecimal.ZERO) != 0) {
                double totalChange = last.getClose().subtract(first.getClose())
                        .divide(first.getClose(), 4, java.math.RoundingMode.HALF_UP)
                        .doubleValue() * 100;
                sb.append(String.format("\n**区间累计涨跌幅**: %+.2f%%（%s → %s）\n",
                        totalChange, first.getDate(), last.getDate()));
            }
        }

        return sb.toString();
    }

    private String formatDecimal(BigDecimal value) {
        return value != null ? String.format("%.2f", value) : "-";
    }
}
