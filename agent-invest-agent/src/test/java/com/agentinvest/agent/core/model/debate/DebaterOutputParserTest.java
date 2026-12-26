package com.agentinvest.agent.core.model.debate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DebaterOutputParserTest {

    private final DebaterOutputParser parser = new DebaterOutputParser();

    @Test
    void parseAcceptsCompleteStructuredOutput() {
        String output = """
                <stance>BULLISH</stance>
                <confidence>0.72</confidence>
                <core_argument>盈利改善且估值仍处于历史低位。</core_argument>

                - 营收同比增长
                - 估值低于行业中位数
                """;

        DebaterOutputParser.ParsedDebaterOutput parsed = parser.parse(output);

        assertThat(parsed.stance()).isEqualTo("BULLISH");
        assertThat(parsed.confidence()).isEqualTo(0.72D);
        assertThat(parsed.coreArgument()).isEqualTo("盈利改善且估值仍处于历史低位。");
    }

    @Test
    void parseRejectsBlankOrIncompleteStructuredOutput() {
        assertThatThrownBy(() -> parser.parse("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("为空");
        assertThatThrownBy(() -> parser.parse("""
                <stance>BULLISH</stance>
                <confidence>0.72</confidence>
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("core_argument");
    }

    @Test
    void parseRejectsUnknownStanceAndOutOfRangeConfidence() {
        assertThatThrownBy(() -> parser.parse("""
                <stance>HOLD</stance>
                <confidence>0.72</confidence>
                <core_argument>等待更多信息。</core_argument>
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("stance");
        assertThatThrownBy(() -> parser.parse("""
                <stance>NEUTRAL</stance>
                <confidence>1.2</confidence>
                <core_argument>等待更多信息。</core_argument>
                """))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("confidence");
    }

    @Test
    void debaterResultIsUsableOnlyWhenStructuredFieldsAreValid() {
        DebaterResult valid = DebaterResult.builder()
                .stance("BEARISH")
                .confidence(0.61D)
                .coreArgument("库存上升压制利润率。")
                .fullOutput("<stance>BEARISH</stance>")
                .failed(false)
                .build();
        DebaterResult invalid = DebaterResult.builder()
                .stance("NEUTRAL")
                .confidence(null)
                .coreArgument("")
                .fullOutput("普通 Markdown")
                .failed(false)
                .build();

        assertThat(valid.isUsable()).isTrue();
        assertThat(invalid.isUsable()).isFalse();
    }
    @Test
    void refineRequiresAndPreservesOwnPreviousDirection() {
        String output = "<stance>REFINE</stance><confidence>0.6</confidence><core_argument>补充风险</core_argument>";
        assertThat(parser.parse(output, "BEARISH").stance()).isEqualTo("BEARISH");
        assertThat(parser.parse(output, "BULLISH").stance()).isEqualTo("BULLISH");
        assertThatThrownBy(() -> parser.parse(output)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parser.parse(output, "REFINE")).isInstanceOf(IllegalArgumentException.class);
        assertThat(parser.parse(output.replace("REFINE", "NEUTRAL"), "BEARISH").stance()).isEqualTo("NEUTRAL");
    }
}
