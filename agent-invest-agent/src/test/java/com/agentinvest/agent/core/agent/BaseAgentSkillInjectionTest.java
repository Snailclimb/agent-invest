package com.agentinvest.agent.core.agent;

import com.agentinvest.agent.core.model.AgentOutput;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.agent.core.model.AnalysisContext;
import com.agentinvest.agent.core.port.LlmUsageRecorderPort;
import com.agentinvest.agent.core.port.SkillKnowledgePort;
import com.agentinvest.agent.core.port.SkillKnowledgePort.SkillSnapshot;
import com.agentinvest.agent.core.port.SkillKnowledgePort.SkillUsageAuditRecord;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.state.InMemoryAgentStateStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回归保护 AgentScope 2.0.1 动态 Skill 链路：BaseAgent.resolveSkillInjection
 * 负责按策略选定的 Skill 列表生成 SkillRepository + SkillFilter，供 ReActAgent 动态加载。
 *
 * 2.0.1 字节码核验结论（与本测试相关）：
 * - SkillFilter 按 composite ID 匹配，而非 skill name。
 * - DynamicSkillMiddleware 接收 resolved Toolkit。
 *
 * 本测试不启动 ReActAgent，只钉住 resolveSkillInjection 的输入/输出契约，
 * 防止后续重构破坏"多 Skill + 角色 applicableRoles 过滤"语义。
 */
class BaseAgentSkillInjectionTest {

    private static final String BASE_PROMPT = "你是研究员。";

    @Test
    void noSkillYieldsNoRepositoryAndKeepsBasePromptUntouched() {
        TestableAgent agent = newAgent(AgentRole.RESEARCHER);
        AnalysisContext context = AnalysisContext.builder()
                .sessionId("session-empty")
                .stockCode("sh600519")
                .build();

        BaseAgent.SkillInjection injection = agent.resolve(BASE_PROMPT, context);

        assertNull(injection.skillRepository());
        assertNull(injection.skillFilter());
        assertEquals(BASE_PROMPT, injection.enhancedPrompt());
        assertTrue(context.getSkillUsageAudits() == null || context.getSkillUsageAudits().isEmpty());
    }

    @Test
    void singleSkillInjectedDirectlyIntoPromptWithoutRepository() {
        AgentSkill skill = skill("skill-research-basic", "基本面研究框架", "基本面研究框架内容");
        SkillSnapshot snapshot = snapshot(skill.getSkillId(), "基本面研究框架", 1, List.of());
        AnalysisContext context = contextWith(List.of(skill), List.of(snapshot));

        TestableAgent agent = newAgent(AgentRole.RESEARCHER);
        BaseAgent.SkillInjection injection = agent.resolve(BASE_PROMPT, context);

        assertNull(injection.skillRepository());
        assertNull(injection.skillFilter());
        assertTrue(injection.enhancedPrompt().contains(skill.getSkillContent()));
        assertTrue(injection.enhancedPrompt().contains("knowledge_skill"));
        assertFalse(injection.enhancedPrompt().contains(skill.getSkillContent())
                && injection.enhancedPrompt().contains("load_skill_through_path"));

        List<SkillUsageAuditRecord> audits = context.getSkillUsageAudits();
        assertEquals(1, audits.size());
        SkillUsageAuditRecord audit = audits.getFirst();
        assertEquals(AgentRole.RESEARCHER.getCode(), audit.getRoleCode());
        assertEquals("DIRECT_PROMPT", audit.getInjectionMode());
        assertTrue(audit.isRegistered());
        assertEquals(skill.getSkillId(), audit.getAgentSkillId());
    }

    @Test
    void multipleSkillsCreateRepositoryWithAllFilterAndRegisterEachAsSkillBox() {
        AgentSkill skillA = skill("skill-a", "技术面框架", "技术面分析步骤");
        AgentSkill skillB = skill("skill-b", "舆情框架", "舆情分析步骤");
        SkillSnapshot snapA = snapshot(skillA.getSkillId(), "技术面框架", 1, List.of());
        SkillSnapshot snapB = snapshot(skillB.getSkillId(), "舆情框架", 2, List.of());
        AnalysisContext context = contextWith(List.of(skillA, skillB), List.of(snapA, snapB));

        TestableAgent agent = newAgent(AgentRole.RESEARCHER);
        BaseAgent.SkillInjection injection = agent.resolve(BASE_PROMPT, context);

        assertNotNull(injection.skillRepository());
        // SkillFilter.all() 每次返回新实例且未重写 equals，只能断言非空 + 模式。
        // RC4 修复点是 Filter 内部按 composite ID 匹配，外部无法直接观测匹配算法，
        // 这里钉住"多 Skill 必须产出 SkillFilter.all() 实例"这个契约即可。
        assertNotNull(injection.skillFilter());

        List<AgentSkill> loaded = injection.skillRepository().getAllSkills();
        assertEquals(2, loaded.size());
        // 注意：AgentSkill.getSkillId() 是计算属性（非 builder 字段），
        // 实际值由 metadata / name / source 派生。这里按对象引用断言，避免依赖派生算法。
        assertTrue(loaded.contains(skillA));
        assertTrue(loaded.contains(skillB));

        List<SkillUsageAuditRecord> audits = context.getSkillUsageAudits();
        assertEquals(2, audits.size());
        assertTrue(audits.stream().allMatch(a -> "SKILL_BOX".equals(a.getInjectionMode())));
        assertTrue(audits.stream().allMatch(SkillUsageAuditRecord::isRegistered));
    }

    @Test
    void repositoryLookupByIdAndNameWhenMultipleSkills() {
        AgentSkill skillA = skill("skill-a", "技术面框架", "技术面步骤");
        AgentSkill skillB = skill("skill-b", "舆情框架", "舆情步骤");
        SkillSnapshot snapA = snapshot(skillA.getSkillId(), "技术面框架", 1, List.of());
        SkillSnapshot snapB = snapshot(skillB.getSkillId(), "舆情框架", 2, List.of());
        AnalysisContext context = contextWith(List.of(skillA, skillB), List.of(snapA, snapB));

        TestableAgent agent = newAgent(AgentRole.RESEARCHER);
        BaseAgent.SkillInjection injection = agent.resolve(BASE_PROMPT, context);

        assertNotNull(injection.skillRepository());
        // RC4 修复点：SkillFilter 按 composite ID 匹配。
        // InMemoryAgentSkillRepository.getSkill 同时支持按 skillId 和按 name 查询（双索引兜底），
        // 这里同时验证两种查询路径都能命中，防 SkillFilter 改回按 name 匹配时静默漏加载。
        assertEquals(skillA, injection.skillRepository().getSkill(skillA.getSkillId()));
        assertEquals(skillA, injection.skillRepository().getSkill(skillA.getName()));
        assertEquals(skillB, injection.skillRepository().getSkill(skillB.getSkillId()));
        assertEquals(skillB, injection.skillRepository().getSkill(skillB.getName()));
    }

    @Test
    void applicableRolesFiltersOutSkillsNotMeantForCurrentRole() {
        AgentSkill researcherOnly = skill("skill-research", "研究员框架", "研究员步骤");
        AgentSkill technicalOnly = skill("skill-technical", "技术面框架", "技术面步骤");
        SkillSnapshot snapResearch = snapshot(researcherOnly.getSkillId(), "研究员框架", 1,
                List.of(AgentRole.RESEARCHER.getCode()));
        SkillSnapshot snapTechnical = snapshot(technicalOnly.getSkillId(), "技术面框架", 2,
                List.of(AgentRole.TECHNICAL_ANALYST.getCode()));
        AnalysisContext context = contextWith(
                List.of(researcherOnly, technicalOnly),
                List.of(snapResearch, snapTechnical));

        // 研究员 Agent：只能看到 researcherOnly（单 Skill 直注）
        TestableAgent researcher = newAgent(AgentRole.RESEARCHER);
        BaseAgent.SkillInjection researcherInjection = researcher.resolve(BASE_PROMPT, context);
        assertNull(researcherInjection.skillRepository());
        assertTrue(researcherInjection.enhancedPrompt().contains(researcherOnly.getSkillContent()));
        assertFalse(researcherInjection.enhancedPrompt().contains(technicalOnly.getSkillContent()));
        assertEquals(1, context.getSkillUsageAudits().size());

        // 技术分析师 Agent：只能看到 technicalOnly
        AnalysisContext technicalContext = contextWith(
                List.of(researcherOnly, technicalOnly),
                List.of(snapResearch, snapTechnical));
        TestableAgent technical = newAgent(AgentRole.TECHNICAL_ANALYST);
        BaseAgent.SkillInjection technicalInjection = technical.resolve(BASE_PROMPT, technicalContext);
        assertNull(technicalInjection.skillRepository());
        assertTrue(technicalInjection.enhancedPrompt().contains(technicalOnly.getSkillContent()));
        assertFalse(technicalInjection.enhancedPrompt().contains(researcherOnly.getSkillContent()));
    }

    @Test
    void allSkillsFilteredOutReturnsBasePromptWithoutRepository() {
        AgentSkill technicalOnly = skill("skill-technical", "技术面框架", "技术面步骤");
        SkillSnapshot snapTechnical = snapshot(technicalOnly.getSkillId(), "技术面框架", 1,
                List.of(AgentRole.TECHNICAL_ANALYST.getCode()));
        AnalysisContext context = contextWith(List.of(technicalOnly), List.of(snapTechnical));

        TestableAgent researcher = newAgent(AgentRole.RESEARCHER);
        BaseAgent.SkillInjection injection = researcher.resolve(BASE_PROMPT, context);

        assertNull(injection.skillRepository());
        assertEquals(BASE_PROMPT, injection.enhancedPrompt());
    }

    // ==================== helpers ====================

    private static TestableAgent newAgent(AgentRole role) {
        return new TestableAgent(role);
    }

    private static AgentSkill skill(String id, String name, String content) {
        return AgentSkill.builder()
                .name(name)
                .description(name + " 描述")
                .skillContent(content)
                .source("test")
                .putMetadata("skillId", id)
                .build();
    }

    private static SkillSnapshot snapshot(String agentSkillId, String skillName, int priority,
                                           List<String> applicableRoles) {
        return new SkillSnapshot(1L, skillName, 1, "test", agentSkillId, priority, applicableRoles);
    }

    private static AnalysisContext contextWith(List<AgentSkill> skills, List<SkillSnapshot> snapshots) {
        return AnalysisContext.builder()
                .sessionId("session-" + System.nanoTime())
                .stockCode("sh600519")
                .availableSkills(skills)
                .availableSkillSnapshots(snapshots)
                .build();
    }

    private static class TestableAgent extends BaseAgent {

        TestableAgent(AgentRole role) {
            super(role, null, new com.agentinvest.agent.core.port.AgentPromptProviderPort() {
                public String getPrompt(AgentRole ignored) { return "base"; }
                public String getPrompt(String key, AnalysisContext context) {
                    try {
                        return new org.springframework.core.io.ClassPathResource("prompts/" + key.toLowerCase(java.util.Locale.ROOT) + ".md")
                                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
                    } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
                }
            }, null, new InMemoryAgentStateStore());
        }

        @Override
        public AgentOutput analyze(AnalysisContext context, Consumer<com.agentinvest.agent.core.model.AgentMessage> messageConsumer) {
            return null;
        }

        BaseAgent.SkillInjection resolve(String basePrompt, AnalysisContext context) {
            // Toolkit 在 resolveSkillInjection 中未被读取（仅作为方法签名参数存在），
            // 传 null 即可，方法体内不会 NPE。
            return resolveSkillInjection(null, basePrompt, context);
        }
    }
}
