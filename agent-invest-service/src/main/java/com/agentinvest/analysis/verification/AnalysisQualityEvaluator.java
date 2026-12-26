package com.agentinvest.analysis.verification;

import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.model.QuoteEvidenceFacts;
import com.agentinvest.agent.core.model.QuoteEvidenceFacts.Evidence;
import com.agentinvest.analysis.verification.vo.AnalysisQualityVO;
import com.agentinvest.analysis.verification.vo.AnalysisQualityVO.FactCheck;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class AnalysisQualityEvaluator {
    public AnalysisQualityVO evaluate(AnalysisContext context, VerdictExtractionResult verdict, BigDecimal referencePrice) {
        List<Evidence> evidence = QuoteEvidenceFacts.collect(context);
        List<FactCheck> checks = new ArrayList<>();
        if (verdict.getEntryPrice() != null) {
            checks.add(check("entryPrice", "frozen-reference", verdict.getEntryPrice(), referencePrice));
        }
        List<?> claims = verdict.getQuoteFacts();
        if (claims != null) {
            for (Object raw : claims.stream().limit(20).toList()) {
                Map<?, ?> claim = raw instanceof Map<?, ?> map ? map : Map.of();
                String field = claim.get("field") instanceof String value ? value : "UNKNOWN";
                String id = claim.get("evidenceId") instanceof String value ? value : "";
                BigDecimal expected = evidence.stream().filter(e -> e.evidenceId().equals(id))
                        .findFirst().map(e -> e.values().get(field)).orElse(null);
                checks.add(check(field, id, decimal(claim.get("value")), expected));
            }
            if (claims.size() > 20) checks.add(check("TOO_MANY_CLAIMS", "", null, null));
        }
        List<String> missingRoles = context.missingResearchRoles();
        boolean conflict = checks.stream().anyMatch(c -> "MISMATCH".equals(c.status()));
        boolean incomplete = !missingRoles.isEmpty() || !VerdictExtractionResult.STATUS_SUCCESS.equals(verdict.getStatus())
                || checks.stream().anyMatch(c -> "UNSUPPORTED".equals(c.status()));
        String status = conflict ? "CONFLICT" : incomplete ? "INCOMPLETE" : checks.isEmpty() ? "UNVERIFIED" : "MATCHED";
        return new AnalysisQualityVO(status, missingRoles, checks, verdict.getAction(), verdict.getConfidence(),
                "MATCHED".equals(status));
    }

    /** 仅使用本轮同股票的冻结行情；禁止模型自报价格或事后补查行情充当历史依据。 */
    public BigDecimal referencePrice(AnalysisContext context) {
        var quote = context.getQuote();
        if (quote != null && QuoteEvidenceFacts.sameStock(quote.getCode(), context.getStockCode())
                && quote.getPrice() != null && quote.getPrice().signum() > 0) return quote.getPrice();
        return QuoteEvidenceFacts.collect(context).stream().map(e -> e.values().get("price"))
                .filter(value -> value != null && value.signum() > 0).findFirst().orElse(null);
    }

    private FactCheck check(String field, String id, BigDecimal claimed, BigDecimal expected) {
        String status = claimed == null || expected == null ? "UNSUPPORTED"
                : claimed.setScale(2, RoundingMode.HALF_UP).compareTo(expected.setScale(2, RoundingMode.HALF_UP)) == 0
                    ? "MATCH" : "MISMATCH";
        return new FactCheck(field, id, claimed, expected, status);
    }

    private BigDecimal decimal(Object value) {
        if (!(value instanceof Number || value instanceof String)) return null;
        try { return new BigDecimal(value.toString()); }
        catch (NumberFormatException ignored) { return null; }
    }
}
