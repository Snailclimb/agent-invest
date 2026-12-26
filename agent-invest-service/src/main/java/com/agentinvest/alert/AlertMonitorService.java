package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertRuleEntity;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.quote.QuoteService;
import com.agentinvest.market.util.StockCodeNormalizer;
import com.agentinvest.market.calendar.TradingCalendarCacheService;
import com.agentinvest.market.calendar.TradingDayDecision;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.StockQuote;
import com.stock.crawler.model.TechnicalIndicators;
import com.stock.crawler.model.TradingDayStatus;
import com.stock.crawler.model.VolumeUnit;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 告警监控服务。
 * 负责扫描价格和技术指标预警，触发事件落库，并复用现有通知渠道。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AlertMonitorService {

    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");

    public static final String RULE_TYPE_PRICE = "PRICE";
    public static final String RULE_TYPE_TECHNICAL = "TECHNICAL";
    public static final String CONDITION_ABOVE = "ABOVE";
    public static final String CONDITION_BELOW = "BELOW";
    public static final String CONDITION_CROSS_UP = "CROSS_UP";
    public static final String CONDITION_CROSS_DOWN = "CROSS_DOWN";
    public static final String CONDITION_CHANGE_PERCENT_UP = "CHANGE_PERCENT_UP";
    public static final String CONDITION_CHANGE_PERCENT_DOWN = "CHANGE_PERCENT_DOWN";
    public static final String CONDITION_VOLUME_SURGE = "VOLUME_SURGE";
    public static final String CONDITION_RSI_OVERBOUGHT = "RSI_OVERBOUGHT";
    public static final String CONDITION_RSI_OVERSOLD = "RSI_OVERSOLD";
    public static final String CONDITION_MACD_GOLDEN_CROSS = "MACD_GOLDEN_CROSS";
    public static final String CONDITION_MACD_DEATH_CROSS = "MACD_DEATH_CROSS";
    public static final String CONDITION_MA5_CROSS_MA10_UP = "MA5_CROSS_MA10_UP";
    public static final String CONDITION_MA5_CROSS_MA10_DOWN = "MA5_CROSS_MA10_DOWN";
    public static final String CONDITION_KDJ_GOLDEN_CROSS = "KDJ_GOLDEN_CROSS";
    public static final String CONDITION_KDJ_DEATH_CROSS = "KDJ_DEATH_CROSS";
    public static final String CONDITION_KDJ_OVERBOUGHT = "KDJ_OVERBOUGHT";
    public static final String CONDITION_KDJ_OVERSOLD = "KDJ_OVERSOLD";
    public static final String CONDITION_BOLL_UPPER_TOUCH = "BOLL_UPPER_TOUCH";
    public static final String CONDITION_BOLL_LOWER_TOUCH = "BOLL_LOWER_TOUCH";
    public static final String CONDITION_BOLL_BREAK_UPPER = "BOLL_BREAK_UPPER";
    public static final String CONDITION_BOLL_BREAK_LOWER = "BOLL_BREAK_LOWER";

    private final MarketDataService marketDataService;
    private final AlertRuleService alertRuleService;
    private final AlertTriggerService alertTriggerService;
    private final AlertBaselineStore baselines;
    private final Clock clock;
    private final TradingCalendarCacheService tradingCalendarCacheService;

    /**
     * 交易时段每 10 秒检查价格预警。
     */
    public void checkPriceAlerts() {
        if (!isMarketOpen()) {
            return;
        }

        List<AlertRuleEntity> rules = loadActiveRules(RULE_TYPE_PRICE);
        if (rules.isEmpty()) {
            return;
        }

        Map<String, List<AlertRuleEntity>> rulesByStock = groupRulesByStock(rules);
        long scanTime = clock.millis();
        Map<String, StockQuote> quotesByStock = loadQuotesByStock(rulesByStock.keySet().stream().toList());

        for (Map.Entry<String, List<AlertRuleEntity>> entry : rulesByStock.entrySet()) {
            String stockCode = entry.getKey();
            List<AlertRuleEntity> stockRules = entry.getValue();
            try {
                StockQuote quote = quotesByStock.get(normalizeQuoteCode(stockCode));
                if (quote == null || quote.isStale() || quote.getPrice() == null) {
                    continue;
                }
                BigDecimal currentPrice = quote.getPrice();
                var sample = baselines.price(stockCode, scanTime, quoteTime(quote), currentPrice);
                if (!sample.accepted()) continue;
                BigDecimal volumeRatio = requiresVolumeRatio(stockRules)
                        ? calculateVolumeRatio(stockCode, quote)
                        : null;
                triggerMatchedPriceRules(quote, sample.previous(), volumeRatio, stockRules);
            } catch (Exception e) {
                log.warn("check_price_alert_failed stockCode={}", stockCode, e);
            }
        }
    }

    private Map<String, StockQuote> loadQuotesByStock(List<String> stockCodes) {
        Map<String, StockQuote> result = new LinkedHashMap<>();
        for (int start = 0; start < stockCodes.size(); start += QuoteService.MAX_CODES_PER_REQUEST) {
            List<String> batch = stockCodes.subList(start,
                    Math.min(start + QuoteService.MAX_CODES_PER_REQUEST, stockCodes.size()));
            try {
                for (StockQuote quote : marketDataService.getRealTimeQuotes(batch)) {
                    if (quote != null && quote.getCode() != null && !quote.getCode().isBlank()) {
                        result.put(normalizeQuoteCode(quote.getCode()), quote);
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("alert_batch_quote_failed batchStart={} stockCount={} message={}",
                        start, batch.size(), ex.getMessage(), ex);
            }
        }
        return result;
    }

    private String normalizeQuoteCode(String stockCode) {
        return StockCodeNormalizer.normalizeStockCode(stockCode);
    }

    /**
     * 交易时段每 60 秒检查技术指标预警。
     */
    public void checkTechnicalAlerts() {
        if (!isMarketOpen()) {
            return;
        }

        List<AlertRuleEntity> rules = loadActiveRules(RULE_TYPE_TECHNICAL);
        if (rules.isEmpty()) {
            return;
        }

        Map<String, List<AlertRuleEntity>> rulesByStock = groupRulesByStock(rules);
        long scanTime = clock.millis();
        Map<String, StockQuote> quotesByStock = loadQuotesByStock(rulesByStock.keySet().stream().toList());

        for (Map.Entry<String, List<AlertRuleEntity>> entry : rulesByStock.entrySet()) {
            String stockCode = entry.getKey();
            try {
                var result = marketDataService.getTechnicalIndicatorResult(stockCode, 60);
                if (result.stale()) continue;
                TechnicalIndicators indicators = result.indicators();
                if (indicators == null) {
                    continue;
                }
                StockQuote quote = quotesByStock.get(normalizeQuoteCode(stockCode));
                if (quote != null && quote.isStale()) {
                    continue;
                }
                boolean comparable = indicators.getAdjustment() == com.stock.crawler.model.PriceAdjustment.UNADJUSTED
                        || indicators.getAdjustment() == com.stock.crawler.model.PriceAdjustment.INDEX;
                BigDecimal closePrice = quote != null && comparable ? quote.getPrice() : null;
                IndicatorSnapshot current = IndicatorSnapshot.from(indicators, closePrice);
                var sample = baselines.indicators(stockCode, scanTime, result.asOf(), quoteTime(quote), current);
                if (!sample.accepted()) continue;
                triggerMatchedTechnicalRules(current, sample.previous(), entry.getValue());
            } catch (Exception e) {
                log.warn("check_technical_alert_failed stockCode={}", stockCode, e);
            }
        }
    }

    private long quoteTime(StockQuote quote) {
        return quote == null || quote.getTime() == null ? 0 : quote.getTime().atZone(MARKET_ZONE).toInstant().toEpochMilli();
    }

    private List<AlertRuleEntity> loadActiveRules(String ruleType) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(MARKET_ZONE));
        return alertRuleService.list(new LambdaQueryWrapper<AlertRuleEntity>()
                .eq(AlertRuleEntity::getRuleType, ruleType)
                .eq(AlertRuleEntity::getEnabled, true)
                .and(wrapper -> wrapper.isNull(AlertRuleEntity::getExpireAt)
                        .or()
                        .gt(AlertRuleEntity::getExpireAt, now)))
                .stream()
                .filter(rule -> rule.isEligibleToTrigger(now))
                .toList();
    }

    private Map<String, List<AlertRuleEntity>> groupRulesByStock(List<AlertRuleEntity> rules) {
        Map<String, List<AlertRuleEntity>> rulesByStock = new LinkedHashMap<>();
        for (AlertRuleEntity rule : rules) {
            rulesByStock.computeIfAbsent(normalizeQuoteCode(rule.getStockCode()), _ -> new ArrayList<>()).add(rule);
        }
        return rulesByStock;
    }

    private boolean requiresVolumeRatio(List<AlertRuleEntity> rules) {
        return rules.stream().anyMatch(rule -> CONDITION_VOLUME_SURGE.equals(rule.getConditionType()));
    }

    private void triggerMatchedPriceRules(StockQuote quote,
                                          BigDecimal previousPrice,
                                          BigDecimal volumeRatio,
                                          List<AlertRuleEntity> rules) {
        for (AlertRuleEntity rule : rules) {
            try {
                BigDecimal currentValue = PriceTriggerEvaluator.resolveCurrentValue(
                        rule.getConditionType(), quote.getPrice(), quote.getChangePercent(), volumeRatio);
                if (currentValue == null) {
                    continue;
                }
                if (PriceTriggerEvaluator.shouldTrigger(
                        rule, quote.getPrice(), previousPrice, quote.getChangePercent(), volumeRatio)) {
                    triggerRule(rule, currentValue, buildPriceAlertTitle(rule),
                            buildPriceAlertMessage(rule, quote, currentValue), resolveSeverity(rule));
                }
            } catch (RuntimeException e) {
                log.warn("alert_rule_evaluation_failed ruleId={} stockCode={} ruleType={} condition={}",
                        rule.getId(), rule.getStockCode(), rule.getRuleType(), rule.getConditionType(), e);
            }
        }
    }

    private void triggerMatchedTechnicalRules(IndicatorSnapshot current, IndicatorSnapshot previous,
                                              List<AlertRuleEntity> rules) {
        for (AlertRuleEntity rule : rules) {
            try {
                BigDecimal currentValue = TechnicalTriggerEvaluator.resolveCurrentValue(
                        rule.getConditionType(), current);
                if (TechnicalTriggerEvaluator.shouldTrigger(rule, current, previous)) {
                    triggerRule(rule, currentValue, buildTechnicalAlertTitle(rule),
                            buildTechnicalAlertMessage(rule, currentValue), resolveSeverity(rule));
                }
            } catch (RuntimeException e) {
                log.warn("alert_rule_evaluation_failed ruleId={} stockCode={} ruleType={} condition={}",
                        rule.getId(), rule.getStockCode(), rule.getRuleType(), rule.getConditionType(), e);
            }
        }
    }

    private BigDecimal calculateVolumeRatio(String stockCode, StockQuote quote) {
        Long currentVolume = quote.getVolume();
        if (currentVolume == null || currentVolume <= 0) {
            return null;
        }

        List<KLineData> klines = marketDataService.getKLineData(stockCode, "day", 10).stream()
                .filter(k -> k.getDate() != null && k.getVolume() != null && k.getVolume() > 0)
                .sorted(Comparator.comparing(KLineData::getDate).reversed())
                .toList();
        if (klines.isEmpty()) {
            return null;
        }

        LocalDate today = LocalDate.now(clock.withZone(MARKET_ZONE));
        List<KLineData> previousDays = klines.stream()
                .filter(k -> k.getDate().isBefore(today))
                .limit(5)
                .toList();
        if (previousDays.isEmpty()) {
            return null;
        }

        if (previousDays.stream().anyMatch(k -> k.getVolumeUnit() == null
                || k.getVolumeUnit() == VolumeUnit.UNKNOWN)) {
            return null;
        }
        // A 股实时报价成交量为股；日 K 按每根数据的单位归一，避免切源后放大 100 倍。
        BigDecimal totalShares = previousDays.stream()
                .map(k -> BigDecimal.valueOf(k.getVolume()).multiply(
                        k.getVolumeUnit() == VolumeUnit.LOT ? BigDecimal.valueOf(100) : BigDecimal.ONE))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return BigDecimal.valueOf(currentVolume)
                .multiply(BigDecimal.valueOf(previousDays.size()))
                .divide(totalShares, 4, RoundingMode.HALF_UP);
    }

    public void triggerRule(AlertRuleEntity rule, BigDecimal currentValue, String title, String message, String severity) {
        alertTriggerService.createTriggeredEvent(rule, currentValue, title, message, severity)
                .ifPresent(result -> log.info("alert_triggered ruleId={} eventId={} stockCode={}",
                        rule.getId(), result.event().getId(), rule.getStockCode()));
    }

    private String buildPriceAlertTitle(AlertRuleEntity rule) {
        return switch (rule.getConditionType()) {
            case CONDITION_ABOVE -> "价格高于目标";
            case CONDITION_BELOW -> "价格低于目标";
            case CONDITION_CROSS_UP -> "价格向上突破";
            case CONDITION_CROSS_DOWN -> "价格向下跌破";
            case CONDITION_CHANGE_PERCENT_UP -> "日内涨幅触发";
            case CONDITION_CHANGE_PERCENT_DOWN -> "日内跌幅触发";
            case CONDITION_VOLUME_SURGE -> "成交量放大";
            default -> "价格预警触发";
        };
    }

    private String buildPriceAlertMessage(AlertRuleEntity rule, StockQuote quote, BigDecimal currentValue) {
        if (CONDITION_CHANGE_PERCENT_UP.equals(rule.getConditionType())
                || CONDITION_CHANGE_PERCENT_DOWN.equals(rule.getConditionType())) {
            BigDecimal changePercent = quote.getChangePercent();
            String direction = CONDITION_CHANGE_PERCENT_UP.equals(rule.getConditionType()) ? "涨幅" : "跌幅";
            return String.format("%s(%s) 当前%s %.2f%% 已达到预警阈值 %.2f%%",
                    rule.getStockName(), rule.getStockCode(), direction,
                    changePercent == null ? 0D : changePercent.doubleValue(),
                    rule.getTargetValue().abs().doubleValue());
        }
        if (CONDITION_VOLUME_SURGE.equals(rule.getConditionType())) {
            return String.format("%s(%s) 当前成交量已达到近 5 日均量 %.2f 倍，触发阈值 %.2f 倍",
                    rule.getStockName(), rule.getStockCode(),
                    currentValue == null ? 0D : currentValue.doubleValue(),
                    rule.getTargetValue().doubleValue());
        }
        String action = switch (rule.getConditionType()) {
            case CONDITION_ABOVE -> "高于";
            case CONDITION_BELOW -> "低于";
            case CONDITION_CROSS_UP -> "向上突破";
            case CONDITION_CROSS_DOWN -> "向下跌破";
            default -> "触发";
        };
        return String.format("%s(%s) 当前价格 %.2f 已%s预警价 %.2f",
                rule.getStockName(), rule.getStockCode(), quote.getPrice().doubleValue(), action,
                rule.getTargetValue().doubleValue());
    }

    private String buildTechnicalAlertTitle(AlertRuleEntity rule) {
        return switch (rule.getConditionType()) {
            case CONDITION_RSI_OVERBOUGHT -> "RSI 超买";
            case CONDITION_RSI_OVERSOLD -> "RSI 超卖";
            case CONDITION_MACD_GOLDEN_CROSS -> "MACD 金叉";
            case CONDITION_MACD_DEATH_CROSS -> "MACD 死叉";
            case CONDITION_MA5_CROSS_MA10_UP -> "MA5 上穿 MA10";
            case CONDITION_MA5_CROSS_MA10_DOWN -> "MA5 下穿 MA10";
            case CONDITION_KDJ_GOLDEN_CROSS -> "KDJ 金叉";
            case CONDITION_KDJ_DEATH_CROSS -> "KDJ 死叉";
            case CONDITION_KDJ_OVERBOUGHT -> "KDJ 超买";
            case CONDITION_KDJ_OVERSOLD -> "KDJ 超卖";
            case CONDITION_BOLL_UPPER_TOUCH -> "BOLL 触及上轨";
            case CONDITION_BOLL_LOWER_TOUCH -> "BOLL 触及下轨";
            case CONDITION_BOLL_BREAK_UPPER -> "BOLL 突破上轨";
            case CONDITION_BOLL_BREAK_LOWER -> "BOLL 跌破下轨";
            default -> "技术指标预警触发";
        };
    }

    private String buildTechnicalAlertMessage(AlertRuleEntity rule, BigDecimal currentValue) {
        String valueText = currentValue == null ? "-" : String.format("%.4f", currentValue.doubleValue());
        String thresholdText = rule.getTargetValue() == null ? "默认阈值" : String.format("%.2f", rule.getTargetValue().doubleValue());
        return String.format("%s(%s) %s 触发，当前值 %s，阈值 %s",
                rule.getStockName(), rule.getStockCode(), buildTechnicalAlertTitle(rule), valueText, thresholdText);
    }

    static String resolveSeverity(AlertRuleEntity rule) {
        String condition = rule.getConditionType();
        if (CONDITION_BELOW.equals(condition)
                || CONDITION_CROSS_DOWN.equals(condition)
                || CONDITION_CHANGE_PERCENT_DOWN.equals(condition)
                || CONDITION_MACD_DEATH_CROSS.equals(condition)
                || CONDITION_MA5_CROSS_MA10_DOWN.equals(condition)
                || CONDITION_KDJ_DEATH_CROSS.equals(condition)
                || CONDITION_BOLL_BREAK_LOWER.equals(condition)) {
            return "HIGH";
        }
        return "MEDIUM";
    }

    private boolean isMarketOpen() {
        return isMarketOpenAt(LocalDateTime.now(clock.withZone(MARKET_ZONE)));
    }

    /* package-private for testability */
    boolean isMarketOpenAt(LocalDateTime now) {
        TradingDayDecision decision = tradingCalendarCacheService.resolveLocal(now.toLocalDate());
        if (decision.status() != TradingDayStatus.OPEN) {
            return false;
        }

        int timeValue = now.getHour() * 100 + now.getMinute();
        return (timeValue >= 930 && timeValue <= 1130) || (timeValue >= 1300 && timeValue <= 1500);
    }
}
