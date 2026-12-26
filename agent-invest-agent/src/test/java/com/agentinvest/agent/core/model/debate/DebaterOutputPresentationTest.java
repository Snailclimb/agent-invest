package com.agentinvest.agent.core.model.debate;

import static org.assertj.core.api.Assertions.assertThat;

import com.agentinvest.agent.core.model.debate.DebaterOutputParser.ParsedDebaterOutput;
import org.junit.jupiter.api.Test;

class DebaterOutputPresentationTest {

    @Test
    void formatsContractFieldsAndKeepsMarkdownBody() {
        String raw = """
                <stance>BULLISH</stance>
                <confidence>0.55</confidence>
                <core_argument>估值回落且新车周期带来催化。</core_argument>

                - **估值修复**：动态 PE 约 21 倍。
                - **成长催化**：出口量创新高。
                """;

        assertThat(DebaterOutputPresentation.format(
                raw,
                new ParsedDebaterOutput("BULLISH", 0.55D, "估值回落且新车周期带来催化。")))
                .isEqualTo("""
                        **立场：看多（BULLISH） · 置信度：55%**

                        **核心观点**

                        估值回落且新车周期带来催化。

                        - **估值修复**：动态 PE 约 21 倍。
                        - **成长催化**：出口量创新高。""");
    }

    @Test
    void acceptsEscapedCoreArgumentTagsAndListContent() {
        String raw = """
                <stance>BEARISH</stance>
                <confidence>0.65</confidence>
                \\<core_argument>
                - Q1 净利腰斩，盈利承压。
                - 箱体震荡且量能不足。
                \\</core_argument>
                """;

        assertThat(DebaterOutputPresentation.format(
                raw,
                new ParsedDebaterOutput("BEARISH", 0.65D, "- Q1 净利腰斩，盈利承压。\n- 箱体震荡且量能不足。")))
                .doesNotContain("core_argument", "\\<")
                .contains("立场：看空（BEARISH）", "置信度：65%", "- Q1 净利腰斩");
    }
}
