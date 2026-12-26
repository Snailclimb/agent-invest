package com.agentinvest.analysis;

import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.util.AnalysisReportBuilder;
import com.agentinvest.analysis.verification.AnalysisVerificationService;
import com.agentinvest.agent.core.model.AgentRole;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.skill.SkillDomainService;
import com.agentinvest.skill.entity.SessionSkillUsageAuditEntity;
import com.agentinvest.skill.vo.SkillUsageReviewVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 分析报告服务
 *
 * 构建包含 Skill 使用复盘的完整 Markdown 报告，
 * 替代原有的 static AnalysisReportBuilder。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisReportService {

    private final AnalysisSessionService sessionService;
    private final SkillDomainService skillDomainService;
    private final AnalysisVerificationService verificationService;

    /**
     * 构建 Markdown 格式的分析报告（含 Skill 使用复盘）
     *
     * @param sessionId 会话 ID
     * @param userId    用户 ID（用于权限校验）
     * @return Markdown 格式的报告内容
     */
    public String buildMarkdownReport(String sessionId, Long userId) {
        AnalysisSessionEntity session = sessionService.getBySessionIdAndUser(sessionId, userId);
        if (session == null) {
            throw new BusinessException(ResultCode.FORBIDDEN, "会话不存在或无权限访问");
        }

        // 基础报告
        String baseReport = AnalysisReportBuilder.buildMarkdownReport(session)
                + AnalysisReportBuilder.buildReturnComparisonSection(verificationService.getBySessionId(userId, sessionId));

        // Skill 使用复盘
        try {
            SkillUsageReviewVO review = skillDomainService.getSessionSkillUsageReview(sessionId);
            if (review != null && review.getTotalSkills() != null && review.getTotalSkills() > 0) {
                return baseReport + "\n\n" + buildSkillReviewSection(review);
            }
        } catch (Exception ex) {
            log.warn("skill_review_section_failed sessionId={} message={}", sessionId, ex.getMessage());
        }

        return baseReport;
    }

    /**
     * 构建 Skill 使用复盘 Markdown 区块
     */
    private String buildSkillReviewSection(SkillUsageReviewVO review) {
        StringBuilder sb = new StringBuilder();
        sb.append("## Skill 使用复盘\n\n");

        // 概要
        sb.append("- 涉及技能数: ").append(review.getTotalSkills()).append("\n");
        sb.append("- 直注模式: ").append(review.getDirectPromptCount()).append("\n");
        sb.append("- SkillBox 模式: ").append(review.getSkillBoxCount()).append("\n");
        sb.append("- 真实加载: ").append(review.getLoadedCount()).append("\n");
        sb.append("- 输出体现: ").append(review.getReferencedCount()).append("\n\n");

        // 明细表格
        sb.append("| Skill | 版本 | 角色 | 注入方式 | 真实加载 | 输出体现 | 关键步骤 | 缺失原因 |\n");
        sb.append("| --- | --- | --- | --- | --- | --- | --- | --- |\n");

        for (SkillUsageReviewVO.SkillUsageAuditVO audit : review.getAudits()) {
            sb.append("| ").append(audit.getSkillName() != null ? audit.getSkillName() : "-");

            sb.append(" | v").append(audit.getSkillVersion() != null ? audit.getSkillVersion() : "-");

            sb.append(" | ").append(formatRoleName(audit.getRoleCode()));

            sb.append(" | ").append(formatInjectionMode(audit.getInjectionMode()));

            sb.append(" | ").append(formatLoaded(audit));

            sb.append(" | ").append(Boolean.TRUE.equals(audit.getReferencedInOutput()) ? "是" : "否");

            sb.append(" | ").append(audit.getAppliedSteps() != null && !audit.getAppliedSteps().isEmpty()
                    ? String.join("、", audit.getAppliedSteps()) : "-");

            sb.append(" | ").append(formatMissingReason(audit.getMissingReason()));

            sb.append(" |\n");
        }

        return sb.toString();
    }

    private String formatRoleName(String roleCode) {
        if (roleCode == null) return "-";
        try {
            return AgentRole.fromCode(roleCode).getName();
        } catch (IllegalArgumentException e) {
            return roleCode;
        }
    }

    private String formatInjectionMode(String mode) {
        if (mode == null) return "-";
        return "DIRECT_PROMPT".equals(mode) ? "直注" : "SkillBox";
    }

    private String formatLoaded(SkillUsageReviewVO.SkillUsageAuditVO audit) {
        if ("DIRECT_PROMPT".equals(audit.getInjectionMode())) {
            return "N/A（直注）";
        }
        if (Boolean.TRUE.equals(audit.getLoadRequested())) {
            return Boolean.TRUE.equals(audit.getLoadSucceeded()) ? "是" : "失败";
        }
        return "否";
    }

    private String formatMissingReason(String reason) {
        if (reason == null || reason.isBlank()) return "-";
        return switch (reason) {
            case "OUTPUT_NOT_REFERENCED" -> "输出未体现";
            case "SKILL_BOX_NOT_LOADED" -> "未触发加载";
            case "SKILL_LOAD_FAILED" -> "Skill 加载失败";
            default -> reason;
        };
    }
}
