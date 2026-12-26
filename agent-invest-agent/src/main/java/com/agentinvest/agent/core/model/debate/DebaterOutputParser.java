package com.agentinvest.agent.core.model.debate;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Parses and validates the compact XML contract returned by a debate model.
 */
@Component
public class DebaterOutputParser {

    private static final Set<String> VALID_STANCES = Set.of("BULLISH", "BEARISH", "NEUTRAL");
    private static final Pattern STANCE_TAG_PATTERN = tagPattern("stance");
    private static final Pattern CONFIDENCE_TAG_PATTERN = tagPattern("confidence");
    private static final Pattern CORE_ARGUMENT_TAG_PATTERN = tagPattern("core_argument");

    public ParsedDebaterOutput parse(String output) {
        return parse(output, null);
    }

    /** REFINE 是回应类型；仅在有本人上一轮有效方向时继承方向，不猜测新的方向。 */
    public ParsedDebaterOutput parse(String output, String previousStance) {
        if (output == null || output.isBlank()) {
            throw new IllegalArgumentException("辩手输出为空");
        }

        String stance = requireTag(output, STANCE_TAG_PATTERN, "stance").toUpperCase(Locale.ROOT);
        if ("REFINE".equals(stance) && previousStance != null && VALID_STANCES.contains(previousStance)) {
            stance = previousStance;
        }
        if (!VALID_STANCES.contains(stance)) {
            throw new IllegalArgumentException(
                    "stance 必须是 BULLISH、BEARISH 或 NEUTRAL，实际为 " + stance);
        }

        String confidenceText = requireTag(output, CONFIDENCE_TAG_PATTERN, "confidence");
        double confidence;
        try {
            confidence = Double.parseDouble(confidenceText);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("confidence 必须是 0.0 到 1.0 之间的数字", ex);
        }
        if (!Double.isFinite(confidence) || confidence < 0D || confidence > 1D) {
            throw new IllegalArgumentException("confidence 必须位于 0.0 到 1.0 之间");
        }

        String coreArgument = requireTag(output, CORE_ARGUMENT_TAG_PATTERN, "core_argument");
        return new ParsedDebaterOutput(stance, confidence, coreArgument);
    }

    private static Pattern tagPattern(String tagName) {
        return Pattern.compile(
                "<" + tagName + "(?:\\s+[^>]*)?>(.*?)</" + tagName + ">",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    }

    private static String requireTag(String output, Pattern pattern, String tagName) {
        Matcher matcher = pattern.matcher(output);
        if (!matcher.find() || matcher.group(1) == null || matcher.group(1).isBlank()) {
            throw new IllegalArgumentException("辩手输出缺少有效的 <" + tagName + "> 标签");
        }
        return matcher.group(1).trim();
    }

    public record ParsedDebaterOutput(
            String stance,
            double confidence,
            String coreArgument
    ) {}
}
