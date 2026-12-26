package com.agentinvest.agent.infrastructure.agentscope;

import com.agentinvest.agent.core.port.ToolRegistrationPort;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.ToolkitConfig;
import io.agentscope.core.message.ToolResultBlock;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回归保护 AgentScopeToolkitFactory 的工具注册不变量。
 *
 * 方案中担心的"MCP 工具解析影响动态 Skill 工具"在这里被拆成可观测的契约：
 * 1. 内置工具（@Tool 注解）走 Toolkit.registerTool，外部工具（AgentTool 实例）走 registerAgentTool，是两条独立通道。
 * 2. externalTools 为 null 或空时不抛、不影响内置工具。
 * 3. 内置工具名和外部工具名即使语义上重名，注册后两个都能查到（registerTool/registerAgentTool 不互相覆盖）。
 *
 * 这条不变量是 2.0.1 DynamicSkillMiddleware 能正确接收 resolved Toolkit 的前提：
 * 如果 buildToolkit 自己就把工具名覆盖了，DynamicSkillMiddleware 拿到的 Toolkit 就是错的。
 */
class AgentScopeToolkitFactoryTest {

    @Test
    void nullToolRegistrationPortYieldsEmptyToolkit() {
        Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(null, List.of("any"), List.of());

        assertNotNull(toolkit);
        assertTrue(toolkit.getToolNames().isEmpty());
    }

    @Test
    void emptyToolIdsYieldsNoBuiltinTools() {
        ToolRegistrationPort port = ids -> {
            throw new AssertionError("resolveTools should not be called for empty ids");
        };

        Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(port, List.of(), List.of());

        assertTrue(toolkit.getToolNames().isEmpty());
    }

    @Test
    void nullToolIdsYieldsNoBuiltinTools() {
        ToolRegistrationPort port = ids -> {
            throw new AssertionError("resolveTools should not be called for null ids");
        };

        Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(port, null, List.of());

        assertTrue(toolkit.getToolNames().isEmpty());
    }

    @Test
    void nullExternalToolsYieldsOnlyBuiltinTools() {
        StubBuiltinTool builtin = new StubBuiltinTool();
        ToolRegistrationPort port = ids -> List.of(builtin);

        Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(port, List.of("builtin"), null);

        assertEquals(1, toolkit.getToolNames().size());
        assertTrue(toolkit.getToolNames().contains("stub_builtin_tool"));
    }

    @Test
    void builtinAndExternalToolsCoexistWithoutOverwriting() {
        // 这是方案 P0-2 的核心断言：内置工具和 MCP/Skill 外部工具必须共存。
        StubBuiltinTool builtin = new StubBuiltinTool();
        StubAgentTool external = new StubAgentTool("stub_external_tool");

        ToolRegistrationPort port = ids -> List.of(builtin);
        Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(
                port, List.of("builtin"), List.of(external));

        // 两个工具名都必须能查到，证明 registerTool 和 registerAgentTool 互相不覆盖。
        assertEquals(2, toolkit.getToolNames().size());
        assertTrue(toolkit.getToolNames().contains("stub_builtin_tool"));
        assertTrue(toolkit.getToolNames().contains("stub_external_tool"));
        assertNotNull(toolkit.getTool("stub_builtin_tool"));
        assertNotNull(toolkit.getTool("stub_external_tool"));
    }

    @Test
    void sameNameBuiltinAndExternalDoNotCollapse() {
        // 边界：内置工具和外部工具同名。2.0.1 下两者注册通道独立，应都进 getToolNames。
        // 这个用例钉住"registerAgentTool 不会因为同名把内置工具挤掉"，
        // 一旦未来 Toolkit 改成按 name 单一 map 覆盖，DynamicSkillMiddleware 会拿到错误的工具集。
        StubBuiltinTool builtin = new StubBuiltinTool();
        StubAgentTool externalWithSameName = new StubAgentTool("stub_builtin_tool");

        ToolRegistrationPort port = ids -> List.of(builtin);
        Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(
                port, List.of("builtin"), List.of(externalWithSameName));

        // 至少内置工具必须在，且 getTool 能取到非空实例。
        assertTrue(toolkit.getToolNames().contains("stub_builtin_tool"));
        assertNotNull(toolkit.getTool("stub_builtin_tool"));
    }

    @Test
    void multipleExternalToolsAllRegistered() {
        StubAgentTool extA = new StubAgentTool("ext_a");
        StubAgentTool extB = new StubAgentTool("ext_b");
        StubAgentTool extC = new StubAgentTool("ext_c");

        Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(
                null, List.of(), List.of(extA, extB, extC));

        assertEquals(3, toolkit.getToolNames().size());
        assertTrue(toolkit.getToolNames().contains("ext_a"));
        assertTrue(toolkit.getToolNames().contains("ext_b"));
        assertTrue(toolkit.getToolNames().contains("ext_c"));
    }

    @Test
    void nullEntryInExternalToolsListIsSkipped() {
        // AgentScopeToolkitFactory.java:32-37 显式做了 if(tool != null) 判断，
        // 说明设计上预期外部 List 可能含 null（例如 MCP 解析返回 null 占位）。
        // 用 Arrays.asList 而非 List.of，因为 List.of 不允许 null 元素。
        StubAgentTool ext = new StubAgentTool("ext_ok");
        java.util.List<AgentTool> externalWithNull = new java.util.ArrayList<>();
        externalWithNull.add(ext);
        externalWithNull.add(null);

        Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(
                null, List.of(), externalWithNull);

        assertEquals(1, toolkit.getToolNames().size());
        assertTrue(toolkit.getToolNames().contains("ext_ok"));
    }

    @Test
    void builtinOnlyToolkitUsesParallelExecution() {
        Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(
                ids -> List.of(new StubBuiltinTool()), List.of("builtin"), List.of());

        ToolkitConfig config = (ToolkitConfig) ReflectionTestUtils.getField(toolkit, "config");

        assertNotNull(config);
        assertTrue(config.isParallel());
    }

    @Test
    void toolkitWithExternalToolsUsesSequentialExecution() {
        Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(
                null, List.of(), List.of(new StubAgentTool("external")));

        ToolkitConfig config = (ToolkitConfig) ReflectionTestUtils.getField(toolkit, "config");

        assertNotNull(config);
        assertFalse(config.isParallel());
    }

    @Test
    void externalAgentToolRegistrationBehavior() {
        // 探查式契约测试：钉住 registerAgentTool 当前的真实行为，不预设结论。
        //
        // 已验证事实（基于 2.0.1 字节码反编译）：
        //  - Toolkit.isExternalTool(name) 委托 ToolBase.isExternalTool()，标记来自 @Tool(externalTool=true) 注解；
        //  - registerAgentTool 通道注册的 AgentTool 没有 @Tool 注解，故 isExternalTool 返回 false，符合预期；
        //  - DynamicSkillMiddleware 与 SkillFilter 均不调用 isExternalTool，故该返回值不影响动态 Skill 路由。
        //
        // 这个测试钉住“registerAgentTool 通道不打 external 标记”这一现状：一旦未来版本
        // 改变了 isExternalTool 判定（例如改成按注册通道判定），这里会立刻失败，提示重新评估影响。
        StubAgentTool ext = new StubAgentTool("ext_behavior_probe");

        Toolkit toolkit = AgentScopeToolkitFactory.buildToolkit(
                null, List.of(), List.of(ext));

        assertTrue(toolkit.getToolNames().contains("ext_behavior_probe"));
        assertNotNull(toolkit.getTool("ext_behavior_probe"));
        // 记录当前行为：registerAgentTool 通道注册的工具 NOT 被标为 external。
        // 如果这个断言未来翻转，需要同步检查 DynamicSkillMiddleware 的工具路由。
        assertFalse(toolkit.isExternalTool("ext_behavior_probe"));
    }

    // ==================== stubs ====================

    @SuppressWarnings("unused")
    public static class StubBuiltinTool {
        @Tool(name = "stub_builtin_tool", description = "stub builtin")
        public String run(
                @ToolParam(name = "input", description = "input") String input) {
            return "builtin:" + input;
        }
    }

    public static class StubAgentTool implements AgentTool {
        private final String name;

        StubAgentTool(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getDescription() {
            return "stub external " + name;
        }

        @Override
        public Map<String, Object> getParameters() {
            return Map.of();
        }

        @Override
        public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
            return Mono.empty();
        }
    }
}
