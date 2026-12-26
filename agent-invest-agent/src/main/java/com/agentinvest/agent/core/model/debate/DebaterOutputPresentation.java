package com.agentinvest.agent.core.model.debate;

import com.agentinvest.agent.core.model.debate.DebaterOutputParser.ParsedDebaterOutput;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Converts the debater's internal XML contract into user-facing Markdown.
 */
public final class DebaterOutputPresentation {

    private static final Map<String, String> STANCE_LABELS = Map.of(
            "BULLISH", "看多",
            "BEARISH", "看空",
            "NEUTRAL", "中性");
    private static final String[] CONTRACT_TAGS = {"stance", "confidence", "core_argument"};

    private DebaterOutputPresentation() {
    }

    public static String format(String rawOutput, ParsedDebaterOutput parsed) {
        if (parsed == null) {
            return rawOutput == null ? "" : rawOutput.trim();
        }

        String stance = parsed.stance().toUpperCase(Locale.ROOT);
        String stanceLabel = STANCE_LABELS.get(stance);
        String headline = "立场："
                + (stanceLabel != null ? stanceLabel + "（" + stance + "）" : stance)
                + " · 置信度：" + formatConfidence(parsed.confidence());

        String body = rawOutput == null ? "" : rawOutput;
        for (String tagName : CONTRACT_TAGS) {
            body = tagBlockPattern(tagName).matcher(body).replaceAll("");
        }
        body = orphanTagPattern().matcher(body).replaceAll("").trim();

        StringBuilder markdown = new StringBuilder()
                .append("**").append(headline).append("**")
                .append("\n\n**核心观点**\n\n")
                .append(parsed.coreArgument().trim());
        if (rawOutput != null && Pattern.compile("<stance>\\s*REFINE\\s*</stance>", Pattern.CASE_INSENSITIVE)
                .matcher(rawOutput).find()) {
            markdown.append("\n\n本轮仅声明修订观点，结构化方向沿用该辩手上一轮有效方向。");
        }
        if (!body.isBlank()) {
            markdown.append("\n\n").append(body);
        }
        return markdown.toString().trim();
    }

    private static Pattern tagBlockPattern(String tagName) {
        return Pattern.compile(
                "\\\\?<\\s*" + Pattern.quote(tagName)
                        + "(?:\\s+[^>]*)?>(.*?)\\\\?<\\s*/\\s*"
                        + Pattern.quote(tagName) + "\\s*>",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    }

    private static Pattern orphanTagPattern() {
        return Pattern.compile(
                "\\\\?<\\s*/?\\s*(?:stance|confidence|core_argument)(?:\\s+[^>]*)?>",
                Pattern.CASE_INSENSITIVE);
    }

    private static String formatConfidence(double confidence) {
        return BigDecimal.valueOf(confidence * 100D)
                .setScale(1, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString() + "%";
    }
}
