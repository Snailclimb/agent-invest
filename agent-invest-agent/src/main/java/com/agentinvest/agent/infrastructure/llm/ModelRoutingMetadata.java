package com.agentinvest.agent.infrastructure.llm;

import java.math.BigDecimal;
import java.util.Map;
import java.util.LinkedHashMap;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Operator-declared model metadata, never a measured capability claim. No credentials belong here. */
@Data
@Component
@ConfigurationProperties(prefix = "app.llm.routing")
public class ModelRoutingMetadata {
    private Map<String, Entry> models = new LinkedHashMap<>();

    public Entry find(String provider, String model) {
        return models.get(provider + "/" + model);
    }

    @Data
    public static class Entry {
        private LLMSmartRoutingService.ModelTier tier = LLMSmartRoutingService.ModelTier.UNKNOWN;
        private Double costWeight;
        private BigDecimal inputPer1k;
        private BigDecimal outputPer1k;
        public void setCostWeight(Double value) {
            if (value != null && (!Double.isFinite(value) || value < 0 || value > 1))
                throw new IllegalArgumentException("costWeight must be between zero and one");
            costWeight = value;
        }
        public void setInputPer1k(BigDecimal value) { inputPer1k = nonNegative(value); }
        public void setOutputPer1k(BigDecimal value) { outputPer1k = nonNegative(value); }
        private BigDecimal nonNegative(BigDecimal value) {
            if (value != null && value.signum() < 0) throw new IllegalArgumentException("Model price must not be negative");
            return value;
        }
    }
}
