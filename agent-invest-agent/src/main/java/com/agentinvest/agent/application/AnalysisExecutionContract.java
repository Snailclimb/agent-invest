package com.agentinvest.agent.application;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;

import java.util.List;
import java.util.Set;

/** 请求范围与成功条件共用一个契约；targetRoles 始终保留用户请求，不写入展开的依赖。 */
public final class AnalysisExecutionContract {

    private static final Set<String> TARGETABLE_ROLES = Set.of(
            "RESEARCHER", "TECHNICAL_ANALYST", "SENTIMENT_ANALYST", "PORTFOLIO_MANAGER");

    private AnalysisExecutionContract() { }

    public static List<String> normalizeTargetRoles(String mode, List<String> roles) {
        if (roles == null || roles.isEmpty()) {
            return List.of();
        }
        for (String role : roles) {
            if (role == null || !TARGETABLE_ROLES.contains(role)) {
                throw new IllegalArgumentException("不支持的定向分析角色：" + role);
            }
        }
        if ("DEBATE".equals(mode)) {
            throw new IllegalArgumentException("辩论模式暂不支持指定角色，请切换流水线模式或移除角色提及");
        }
        return roles.stream().distinct().toList();
    }

    public static boolean requiresDecision(AnalysisContext context) {
        List<String> roles = context.getTargetRoles();
        return "DEBATE".equals(context.getAnalysisMode()) || roles == null || roles.isEmpty()
                || roles.contains(AgentRole.PORTFOLIO_MANAGER.getCode());
    }

    public static void validateResult(AnalysisContext context) {
        List<String> requested = normalizeTargetRoles(context.getAnalysisMode(), context.getTargetRoles());
        List<AgentRole> required = requiresDecision(context)
                ? List.of(AgentRole.PORTFOLIO_MANAGER)
                : requested.stream().map(AgentRole::fromCode).toList();
        List<String> failures = required.stream().filter(role -> {
            AgentOutput output = context.getAgentOutputs().get(role);
            return output == null || output.getStatus() != AgentOutput.AgentStatus.COMPLETED
                    || output.getFullOutput() == null || output.getFullOutput().isBlank();
        }).map(AgentRole::getName).toList();
        if (!failures.isEmpty()) {
            throw new IllegalStateException(String.join("、", failures)
                    + "未生成有效结论，分析失败；已保留其他角色输出供查看");
        }
    }
}
