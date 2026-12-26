package com.agentinvest.agent.application.prompt;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 上下文压缩服务
 * 用于压缩 Agent 之间传递的上下文，控制 Token 消耗
 */
@Slf4j
@Service
public class ContextCompressionService {

    // Token 估算比例（中文约 1.5 字符/token）
    private static final double CHARS_PER_TOKEN = 1.5;

    // core_thesis 提取正则
    private static final Pattern CORE_THESIS_PATTERN = Pattern.compile(
            "<core_thesis>\\s*([\\s\\S]*?)\\s*</core_thesis>",
            Pattern.CASE_INSENSITIVE
    );

    /**
     * 压缩研究员输出，提取核心信息传递给下游 Agent
     */
    public String compressResearcherOutput(String researcherOutput, int maxTokens) {
        if (researcherOutput == null || researcherOutput.isBlank()) {
            return "";
        }

        int maxChars = (int) (maxTokens * CHARS_PER_TOKEN);

        // 1. 优先提取 core_thesis
        String coreThesis = extractCoreThesis(researcherOutput);

        // 2. 提取关键段落
        List<String> keySegments = extractKeySegments(researcherOutput);

        // 3. 组合压缩结果
        StringBuilder compressed = new StringBuilder();

        if (!coreThesis.isBlank()) {
            compressed.append("[核心论点] ").append(coreThesis).append("\n\n");
        }

        int remainingChars = maxChars - compressed.length();
        for (String segment : keySegments) {
            if (segment.length() < remainingChars) {
                compressed.append(segment).append("\n\n");
                remainingChars -= segment.length();
            } else if (remainingChars > 100) {
                compressed.append(segment.substring(0, remainingChars - 10)).append("...\n");
                break;
            }
        }

        String result = compressed.toString().trim();
        log.debug("context_compressed original_chars={} compressed_chars={} estimated_tokens={}",
                researcherOutput.length(), result.length(), estimateTokens(result));

        return result;
    }

    /**
     * 压缩多个 Agent 输出用于投资经理综合决策
     */
    public String compressMultiAgentOutputs(
            String technicalThesis,
            String fundamentalThesis,
            String sentimentThesis,
            String riskThesis,
            int maxTokensPerAgent) {

        int maxCharsPerAgent = (int) (maxTokensPerAgent * CHARS_PER_TOKEN);

        StringBuilder combined = new StringBuilder();

        combined.append(compressThesis("技术面", technicalThesis, maxCharsPerAgent));
        combined.append(compressThesis("基本面", fundamentalThesis, maxCharsPerAgent));
        combined.append(compressThesis("舆情", sentimentThesis, maxCharsPerAgent));
        combined.append(compressThesis("风险", riskThesis, maxCharsPerAgent));

        return combined.toString().trim();
    }

    private String compressThesis(String label, String thesis, int maxChars) {
        if (thesis == null || thesis.isBlank()) {
            return "[" + label + "] 无数据\n\n";
        }

        String cleaned = thesis.trim();
        if (cleaned.length() > maxChars) {
            cleaned = cleaned.substring(0, maxChars - 5) + "...";
        }

        return "[" + label + "] " + cleaned + "\n\n";
    }

    private String extractCoreThesis(String output) {
        Matcher matcher = CORE_THESIS_PATTERN.matcher(output);
        if (matcher.find()) {
            return matcher.group(1).trim();
        }
        return "";
    }

    private List<String> extractKeySegments(String output) {
        List<String> segments = new ArrayList<>();

        String freshnessSegment = extractSegmentByKeywords(output,
                "时效", "数据时间", "校验", "过期");
        if (!freshnessSegment.isBlank()) {
            segments.add("[时效性] " + freshnessSegment);
        }

        String financialSegment = extractSegmentByKeywords(output,
                "财务", "营收", "净利润", "ROE", "毛利率", "负债");
        if (!financialSegment.isBlank()) {
            segments.add("[财务要点] " + financialSegment);
        }

        String reportSegment = extractSegmentByKeywords(output,
                "研报", "券商", "机构", "评级", "目标价");
        if (!reportSegment.isBlank()) {
            segments.add("[机构观点] " + reportSegment);
        }

        String riskSegment = extractSegmentByKeywords(output,
                "风险", "注意", "警惕", "下跌", "利空");
        if (!riskSegment.isBlank()) {
            segments.add("[风险提示] " + riskSegment);
        }

        return segments;
    }

    private String extractSegmentByKeywords(String output, String... keywords) {
        String[] paragraphs = output.split("\n\n");

        for (String paragraph : paragraphs) {
            String lowerPara = paragraph.toLowerCase();
            for (String keyword : keywords) {
                if (lowerPara.contains(keyword.toLowerCase())) {
                    String trimmed = paragraph.trim();
                    if (trimmed.length() > 300) {
                        trimmed = trimmed.substring(0, 297) + "...";
                    }
                    return trimmed;
                }
            }
        }
        return "";
    }

    public int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return (int) Math.ceil(text.length() / CHARS_PER_TOKEN);
    }

    public boolean exceedsTokenLimit(String text, int maxTokens) {
        return estimateTokens(text) > maxTokens;
    }

    public String truncateToTokenLimit(String text, int maxTokens) {
        if (text == null || maxTokens <= 0) return "";

        int maxChars = (int) (maxTokens * CHARS_PER_TOKEN);
        if (text.length() <= maxChars) {
            return text;
        }

        String truncated = text.substring(0, maxChars);
        int lastSentenceEnd = Math.max(
                truncated.lastIndexOf('。'),
                Math.max(truncated.lastIndexOf('.'), truncated.lastIndexOf('\n'))
        );

        if (lastSentenceEnd > maxChars * 0.8) {
            return truncated.substring(0, lastSentenceEnd + 1);
        }

        if (maxChars <= 3) {
            return truncated;
        }
        return truncated.substring(0, maxChars - 3) + "...";
    }
}
