package com.agentinvest.agent.infrastructure.tool;

import com.agentinvest.agent.core.port.ToolRegistrationPort;
import com.agentinvest.agent.core.tool.AgentToolBinding;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class SpringToolRegistrationAdapter implements ToolRegistrationPort {

    private final ApplicationContext applicationContext;

    @Override
    public List<Object> resolveTools(List<String> toolIds) {
        if (toolIds == null || toolIds.isEmpty()) {
            return List.of();
        }
        return applicationContext.getBeansWithAnnotation(AgentToolBinding.class).entrySet().stream()
                .filter(entry -> {
                    AgentToolBinding binding = applicationContext.findAnnotationOnBean(entry.getKey(), AgentToolBinding.class);
                    return binding != null && toolIds.contains(binding.value());
                })
                .map(entry -> (Object) entry.getValue())
                .toList();
    }
}
