package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.market.MarketDataService;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.TechnicalIndicators;
import com.stock.crawler.service.TechnicalIndicatorService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AlertBacktestService {

    private static final int[] HORIZONS = {1, 3, 5, 10};
    private static final int PRICE_WARMUP_BARS = 5;
    private static final int INDICATOR_WINDOW = 60;
    private static final String DAILY_PRICE_MESSAGE = "基于日 K 线收盘价回测。";
    private static final String DAILY_PRICE_CROSS_MESSAGE =
            "基于日 K 线近似回测；价格交叉比较相邻交易日收盘价。";
    private static final String DAILY_CHANGE_PERCENT_MESSAGE =
            "基于日 K 线近似回测；涨跌幅使用单个交易日涨跌幅。";
    private static final String DAILY_VOLUME_MESSAGE =
            "基于日 K 线近似回测；成交量倍率使用当日成交量与此前 5 日均量。";
    private static final String DAILY_TECHNICAL_MESSAGE =
            "基于日 K 线近似回测；技术指标按日线滚动窗口计算。";
    private static final String DAILY_TECHNICAL_CROSS_MESSAGE =
            "基于日 K 线近似回测；技术交叉比较相邻交易日指标快照。";

    private final MarketDataService marketDataService;
    private final TechnicalIndicatorService technicalIndicatorService;

    /**
     * 使用日 K 线近似复现规则：价格交叉比较相邻交易日收盘价，涨跌幅使用日涨跌幅，
     * 技术交叉比较相邻交易日的滚动指标快照。
     * 它与盘中调度器的连续采样语义并不等价。
     */
    public BacktestResult backtest(AlertRuleEntity rule, int days) {
        int safeDays = Math.clamp(days, 30, 500);

        if (AlertMonitorService.RULE_TYPE_TECHNICAL.equals(rule.getRuleType())) {
            return backtestTechnical(rule, safeDays);
        }
        return backtestPrice(rule, safeDays);
    }

    private BacktestResult backtestPrice(AlertRuleEntity rule, int days) {
        List<KLineData> klines = marketDataService
                .getKLineData(rule.getStockCode(), "day", days + PRICE_WARMUP_BARS)
                .stream()
                .filter(k -> k.getDate() != null && k.getClose() != null)
                .sorted(Comparator.comparing(KLineData::getDate))
                .toList();
        if (klines.size() < 2) {
            return BacktestResult.unsupported("K 线数据不足，无法回测");
        }

        List<BacktestTrigger> triggers = new ArrayList<>();
        int firstEvaluationIndex = Math.max(0, klines.size() - days);
        for (int i = firstEvaluationIndex; i < klines.size(); i++) {
            KLineData current = klines.get(i);
            KLineData previous = i > 0 ? klines.get(i - 1) : null;
            BigDecimal volumeRatio = AlertMonitorService.CONDITION_VOLUME_SURGE.equals(rule.getConditionType())
                    ? volumeRatio(klines, i)
                    : null;
            BigDecimal triggerValue = PriceTriggerEvaluator.resolveCurrentValue(
                    rule.getConditionType(), current.getClose(), current.getChangePercent(), volumeRatio);
            BigDecimal previousClose = previous == null ? null : previous.getClose();
            if (triggerValue == null || !PriceTriggerEvaluator.shouldTrigger(
                    rule, current.getClose(), previousClose, current.getChangePercent(), volumeRatio)) {
                continue;
            }
            triggers.add(buildTrigger(klines, i, triggerValue));
        }

        return new BacktestResult(
                true, resolveBacktestMessage(rule), days,
                klines.size() - firstEvaluationIndex, triggers.size(),
                averageReturns(triggers), triggers.stream().limit(20).toList()
        );
    }

    private record IndexedSnapshot(int klineIndex, IndicatorSnapshot snapshot) {}

    private BacktestResult backtestTechnical(AlertRuleEntity rule, int days) {
        List<KLineData> klines = marketDataService
                .getKLineData(rule.getStockCode(), "day", days + INDICATOR_WINDOW)
                .stream()
                .filter(k -> k.getDate() != null && k.getClose() != null)
                .sorted(Comparator.comparing(KLineData::getDate))
                .toList();
        if (klines.size() < INDICATOR_WINDOW) {
            return BacktestResult.unsupported("K 线数据不足以计算技术指标");
        }

        List<IndexedSnapshot> indexed = computeRollingSnapshots(klines);
        if (indexed.isEmpty()) {
            return BacktestResult.unsupported("无法计算技术指标");
        }

        List<BacktestTrigger> triggers = new ArrayList<>();
        int firstEvaluationIndex = Math.max(0, indexed.size() - days);
        for (int i = firstEvaluationIndex; i < indexed.size(); i++) {
            IndicatorSnapshot current = indexed.get(i).snapshot();
            IndicatorSnapshot previous = i > 0 ? indexed.get(i - 1).snapshot() : null;
            if (!TechnicalTriggerEvaluator.shouldTrigger(rule, current, previous)) {
                continue;
            }
            BigDecimal triggerValue = TechnicalTriggerEvaluator.resolveCurrentValue(rule.getConditionType(), current);
            int klineIndex = indexed.get(i).klineIndex();
            triggers.add(buildTrigger(klines, klineIndex, triggerValue));
        }

        return new BacktestResult(
                true, resolveBacktestMessage(rule), days,
                indexed.size() - firstEvaluationIndex, triggers.size(),
                averageReturns(triggers), triggers.stream().limit(20).toList()
        );
    }

    private String resolveBacktestMessage(AlertRuleEntity rule) {
        return switch (rule.getConditionType()) {
            case AlertMonitorService.CONDITION_CROSS_UP,
                 AlertMonitorService.CONDITION_CROSS_DOWN -> DAILY_PRICE_CROSS_MESSAGE;
            case AlertMonitorService.CONDITION_CHANGE_PERCENT_UP,
                 AlertMonitorService.CONDITION_CHANGE_PERCENT_DOWN -> DAILY_CHANGE_PERCENT_MESSAGE;
            case AlertMonitorService.CONDITION_VOLUME_SURGE -> DAILY_VOLUME_MESSAGE;
            case AlertMonitorService.CONDITION_MACD_GOLDEN_CROSS,
                 AlertMonitorService.CONDITION_MACD_DEATH_CROSS,
                 AlertMonitorService.CONDITION_MA5_CROSS_MA10_UP,
                 AlertMonitorService.CONDITION_MA5_CROSS_MA10_DOWN,
                 AlertMonitorService.CONDITION_KDJ_GOLDEN_CROSS,
                 AlertMonitorService.CONDITION_KDJ_DEATH_CROSS -> DAILY_TECHNICAL_CROSS_MESSAGE;
            default -> AlertMonitorService.RULE_TYPE_TECHNICAL.equals(rule.getRuleType())
                    ? DAILY_TECHNICAL_MESSAGE
                    : DAILY_PRICE_MESSAGE;
        };
    }

    private List<IndexedSnapshot> computeRollingSnapshots(List<KLineData> klines) {
        List<IndexedSnapshot> result = new ArrayList<>();
        for (int i = INDICATOR_WINDOW - 1; i < klines.size(); i++) {
            List<KLineData> window = klines.subList(i - INDICATOR_WINDOW + 1, i + 1);
            TechnicalIndicators indicators = technicalIndicatorService.calculate(window);
            if (indicators == null) {
                continue;
            }
            BigDecimal closePrice = klines.get(i).getClose();
            result.add(new IndexedSnapshot(i, IndicatorSnapshot.from(indicators, closePrice)));
        }
        return result;
    }

    private BigDecimal volumeRatio(List<KLineData> klines, int index) {
        KLineData current = klines.get(index);
        if (current.getVolume() == null || current.getVolume() <= 0 || index < 5) {
            return null;
        }
        double avg = klines.subList(index - 5, index).stream()
                .filter(k -> k.getVolume() != null && k.getVolume() > 0)
                .mapToLong(KLineData::getVolume)
                .average()
                .orElse(0D);
        if (avg <= 0D) {
            return null;
        }
        return BigDecimal.valueOf(current.getVolume())
                .divide(BigDecimal.valueOf(avg), 4, RoundingMode.HALF_UP);
    }

    private BacktestTrigger buildTrigger(List<KLineData> klines, int index, BigDecimal triggerValue) {
        KLineData current = klines.get(index);
        return new BacktestTrigger(
                current.getDate().toString(),
                current.getClose(),
                triggerValue,
                forwardReturns(klines, index)
        );
    }

    private Map<String, BigDecimal> forwardReturns(List<KLineData> klines, int index) {
        Map<String, BigDecimal> returns = new LinkedHashMap<>();
        for (int horizon : HORIZONS) {
            returns.put("d" + horizon, forwardReturn(klines, index, horizon));
        }
        return returns;
    }

    private BigDecimal forwardReturn(List<KLineData> klines, int index, int days) {
        int targetIndex = index + days;
        if (targetIndex >= klines.size()) {
            return null;
        }
        BigDecimal base = klines.get(index).getClose();
        BigDecimal future = klines.get(targetIndex).getClose();
        if (base == null || future == null || base.compareTo(BigDecimal.ZERO) == 0) {
            return null;
        }
        return future.subtract(base)
                .multiply(BigDecimal.valueOf(100))
                .divide(base, 2, RoundingMode.HALF_UP);
    }

    private Map<String, BigDecimal> averageReturns(List<BacktestTrigger> triggers) {
        Map<String, BigDecimal> averages = new LinkedHashMap<>();
        for (int horizon : HORIZONS) {
            String key = "d" + horizon;
            averages.put(key, average(triggers, key));
        }
        return averages;
    }

    private BigDecimal average(List<BacktestTrigger> triggers, String key) {
        List<BigDecimal> values = triggers.stream()
                .map(t -> t.forwardReturns().get(key))
                .filter(v -> v != null)
                .toList();
        if (values.isEmpty()) {
            return null;
        }
        BigDecimal sum = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return sum.divide(BigDecimal.valueOf(values.size()), 2, RoundingMode.HALF_UP);
    }

    public record BacktestResult(
            boolean supported,
            String message,
            int days,
            int sampleCount,
            int triggerCount,
            Map<String, BigDecimal> averageReturns,
            List<BacktestTrigger> triggers
    ) {
        public BacktestResult {
            averageReturns = averageReturns == null ? null
                    : Collections.unmodifiableMap(new LinkedHashMap<>(averageReturns));
            triggers = triggers == null ? null : List.copyOf(triggers);
        }

        static BacktestResult unsupported(String message) {
            return new BacktestResult(false, message, 0, 0, 0, Map.of(), List.of());
        }
    }

    public record BacktestTrigger(
            String date,
            BigDecimal close,
            BigDecimal triggerValue,
            Map<String, BigDecimal> forwardReturns
    ) {
        public BacktestTrigger {
            forwardReturns = forwardReturns == null ? null
                    : Collections.unmodifiableMap(new LinkedHashMap<>(forwardReturns));
        }
    }
}
