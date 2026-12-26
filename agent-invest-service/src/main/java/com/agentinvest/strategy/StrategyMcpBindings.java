package com.agentinvest.strategy;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.strategy.entity.Strategy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Validates strategy bindings before storage or analysis admission. */
public record StrategyMcpBindings(List<Long> serverIds, Map<String, List<Long>> roleServerIds) {

    public static StrategyMcpBindings from(Strategy strategy) {
        if (strategy == null) {
            return new StrategyMcpBindings(List.of(), Map.of());
        }
        List<Long> serverIds = strategy.getMcpServers() == null
                ? List.of() : parseIds(strategy.getMcpServers(), "mcpServers");
        Map<String, List<Long>> roleServerIds = new LinkedHashMap<>();
        Map<String, ?> roles = strategy.getRoleMcpServers();
        if (roles != null) {
            roles.forEach((role, ids) ->
                    roleServerIds.put(role, parseIds(ids, "roleMcpServers." + role)));
        }
        return new StrategyMcpBindings(serverIds, roleServerIds);
    }

    private static List<Long> parseIds(Object value, String field) {
        if (!(value instanceof List<?> ids)) {
            throw invalid(field, "应为 MCP 服务 ID 列表");
        }
        List<Long> parsed = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            String itemField = field + "[" + i + "]";
            if (!(ids.get(i) instanceof Number number)) {
                throw invalid(itemField, "应为正整数 MCP 服务 ID");
            }
            try {
                long id = new BigDecimal(number.toString()).longValueExact();
                if (id <= 0) {
                    throw invalid(itemField, "应为正整数 MCP 服务 ID");
                }
                parsed.add(id);
            } catch (NumberFormatException | ArithmeticException ex) {
                throw invalid(itemField, "应为正整数 MCP 服务 ID");
            }
        }
        return List.copyOf(parsed);
    }

    private static BusinessException invalid(String field, String reason) {
        return new BusinessException(ResultCode.BAD_REQUEST, "策略 MCP 绑定无效，请检查 " + field + "（" + reason + "）");
    }
}
