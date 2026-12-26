package com.agentinvest.alert;

import com.agentinvest.market.util.StockCodeNormalizer;
import java.math.BigDecimal;
import org.springframework.stereotype.Service;

/** Converts an analysis watch point into an editable alert-rule draft. */
@Service
public class AlertRuleDraftService {

    public AlertRuleDraft buildDraft(String stockCode, String stockName, String watchPoint) {
        String normalizedCode = normalizeStockCode(stockCode);
        String normalizedName = normalize(stockName);
        String sourceText = normalize(watchPoint);
        DraftCondition condition = resolveCondition(sourceText.toLowerCase());
        return new AlertRuleDraft(
                normalizedCode,
                normalizedName.isBlank() ? normalizedCode : normalizedName,
                condition.ruleType(),
                condition.conditionType(),
                condition.targetValue(),
                "来自分析观察点：" + sourceText,
                sourceText,
                condition.confidence(),
                condition.reason()
        );
    }

    private DraftCondition resolveCondition(String text) {
        if (text.contains("macd") && (text.contains("金叉") || text.contains("上穿"))) {
            return technical(AlertMonitorService.CONDITION_MACD_GOLDEN_CROSS, null,
                    "观察点包含 MACD 金叉/上穿信号", "HIGH");
        }
        if (text.contains("macd") && (text.contains("死叉") || text.contains("下穿"))) {
            return technical(AlertMonitorService.CONDITION_MACD_DEATH_CROSS, null,
                    "观察点包含 MACD 死叉/下穿信号", "HIGH");
        }
        if (text.contains("kdj") && (text.contains("金叉") || text.contains("上穿"))) {
            return technical(AlertMonitorService.CONDITION_KDJ_GOLDEN_CROSS, null,
                    "观察点包含 KDJ 金叉/上穿信号", "HIGH");
        }
        if (text.contains("kdj") && (text.contains("死叉") || text.contains("下穿"))) {
            return technical(AlertMonitorService.CONDITION_KDJ_DEATH_CROSS, null,
                    "观察点包含 KDJ 死叉/下穿信号", "HIGH");
        }
        if (text.contains("rsi") && (text.contains("超买") || text.contains("过热"))) {
            return technical(AlertMonitorService.CONDITION_RSI_OVERBOUGHT, new BigDecimal("70"),
                    "观察点包含 RSI 超买/过热信号", "HIGH");
        }
        if (text.contains("rsi") && (text.contains("超卖") || text.contains("低位"))) {
            return technical(AlertMonitorService.CONDITION_RSI_OVERSOLD, new BigDecimal("30"),
                    "观察点包含 RSI 超卖/低位信号", "HIGH");
        }
        if ((text.contains("boll") || text.contains("布林")) && text.contains("上轨")) {
            return technical(AlertMonitorService.CONDITION_BOLL_UPPER_TOUCH, null,
                    "观察点包含 BOLL/布林上轨信号", "MEDIUM");
        }
        if ((text.contains("boll") || text.contains("布林")) && text.contains("下轨")) {
            return technical(AlertMonitorService.CONDITION_BOLL_LOWER_TOUCH, null,
                    "观察点包含 BOLL/布林下轨信号", "MEDIUM");
        }
        if (text.contains("放量") || text.contains("量能") || text.contains("成交量")) {
            return price(AlertMonitorService.CONDITION_VOLUME_SURGE, new BigDecimal("2"),
                    "观察点包含成交量/放量信号", "MEDIUM");
        }
        if (text.contains("跌破") || text.contains("下破") || text.contains("止损")
                || text.contains("支撑")) {
            return price(AlertMonitorService.CONDITION_CROSS_DOWN, null,
                    "观察点包含跌破/支撑/止损信号，请补充目标价格", "MEDIUM");
        }
        if (text.contains("突破") || text.contains("站上") || text.contains("上穿")
                || text.contains("压力位")) {
            return price(AlertMonitorService.CONDITION_CROSS_UP, null,
                    "观察点包含突破/站上/压力位信号，请补充目标价格", "MEDIUM");
        }
        return price(AlertMonitorService.CONDITION_CROSS_UP, null,
                "未识别到明确指标，默认生成价格突破草稿，请人工确认", "LOW");
    }

    private DraftCondition technical(
            String conditionType, BigDecimal targetValue, String reason, String confidence) {
        return new DraftCondition(
                AlertMonitorService.RULE_TYPE_TECHNICAL,
                conditionType,
                targetValue,
                reason,
                confidence
        );
    }

    private DraftCondition price(
            String conditionType, BigDecimal targetValue, String reason, String confidence) {
        return new DraftCondition(
                AlertMonitorService.RULE_TYPE_PRICE,
                conditionType,
                targetValue,
                reason,
                confidence
        );
    }

    private String normalizeStockCode(String stockCode) {
        return StockCodeNormalizer.normalizeStockCode(stockCode);
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    private record DraftCondition(
            String ruleType,
            String conditionType,
            BigDecimal targetValue,
            String reason,
            String confidence
    ) {}

    public record AlertRuleDraft(
            String stockCode,
            String stockName,
            String ruleType,
            String conditionType,
            BigDecimal targetValue,
            String remark,
            String sourceText,
            String confidence,
            String suggestionReason
    ) {}
}
