package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.agent.infrastructure.persistence.mapper.StrategyLlmRoutingMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 策略与 Agent 模型路由查询服务
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class StrategyLlmRoutingService {

    private final StrategyLlmRoutingMapper strategyLlmRoutingMapper;
    private final ObjectMapper objectMapper;

    public String resolveAgentProviderId(Long strategyId, String agentRole) {
        if (strategyId == null || agentRole == null || agentRole.isBlank()) {
            return null;
        }
        String sql = "SELECT llm_config::text FROM strategy_agent_config "
                + "WHERE strategy_id = ? AND agent_role = ? AND enabled = true "
                + "ORDER BY priority ASC, id ASC LIMIT 1";
        String json = queryJson(sql, strategyId, agentRole);
        return parseProviderId(json);
    }

    public String resolveStrategyDefaultProviderId(Long strategyId) {
        if (strategyId == null) {
            return null;
        }
        String sql = "SELECT default_llm_config::text FROM strategy WHERE id = ? LIMIT 1";
        String json = queryJson(sql, strategyId);
        return parseProviderId(json);
    }

    private String queryJson(String sql, Object... args) {
        try {
            if (args.length == 2) {
                return strategyLlmRoutingMapper.selectAgentConfigJson((Long) args[0], String.valueOf(args[1]));
            }
            if (args.length == 1) {
                return strategyLlmRoutingMapper.selectStrategyDefaultJson((Long) args[0]);
            }
            return null;
        } catch (RuntimeException ex) {
            log.warn("strategy_llm_query_failed sql={} message={}", sql, ex.getMessage(), ex);
            return null;
        }
    }

    private String parseProviderId(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root.hasNonNull("providerId")) {
                return root.path("providerId").asText();
            }
            if (root.hasNonNull("provider")) {
                return root.path("provider").asText();
            }
            if (root.hasNonNull("provider_id")) {
                return root.path("provider_id").asText();
            }
            return null;
        } catch (JsonProcessingException ex) {
            log.warn("strategy_llm_parse_provider_failed message={}", ex.getMessage(), ex);
            return null;
        } catch (RuntimeException ex) {
            log.warn("strategy_llm_parse_provider_failed message={}", ex.getMessage(), ex);
            return null;
        }
    }
}
