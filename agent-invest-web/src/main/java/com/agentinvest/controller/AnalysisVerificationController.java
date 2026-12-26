package com.agentinvest.controller;

import com.agentinvest.analysis.verification.AnalysisReviewService;
import com.agentinvest.analysis.verification.AnalysisVerificationRunCoordinator;
import com.agentinvest.analysis.verification.AnalysisVerificationService;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.analysis.verification.vo.AnalysisReviewVO;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationSummaryVO;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationVO;
import com.agentinvest.common.result.Result;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.InputValidator;
import com.agentinvest.common.util.StpUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Map;

@RestController
@RequestMapping("/api/analysis/verification")
@RequiredArgsConstructor
public class AnalysisVerificationController {

    private static final int MIN_REVIEW_KLINE_DAYS = 30;
    private static final int MAX_REVIEW_KLINE_DAYS = 500;

    private final AnalysisVerificationService verificationService;
    private final AnalysisReviewService reviewService;
    private final AnalysisVerificationRunCoordinator runCoordinator;

    @GetMapping("/session/{sessionId}")
    public Result<Map<String, Object>> getBySessionId(@PathVariable String sessionId) {
        Long userId = StpUtils.getUserId();
        return Result.success(verificationService.getSessionResult(userId, sessionId));
    }

    @GetMapping("/summary")
    public Result<AnalysisVerificationSummaryVO> getSummary(
            @RequestParam(required = false) String stockCode,
            @RequestParam(required = false) Long strategyId) {
        Long userId = StpUtils.getUserId();
        return Result.success(verificationService.getSummary(userId, stockCode, strategyId));
    }

    @PostMapping("/run")
    public Result<Integer> runVerification() {
        StpUtils.requireAdmin();
        AnalysisVerificationRunCoordinator.RunResult result = runCoordinator.run(100);
        requireCompleted(result);
        return Result.success(result.processed());
    }

    @PostMapping("/session/{sessionId}/retry")
    public Result<AnalysisVerificationVO> retrySession(@PathVariable("sessionId") String sessionId) {
        StpUtils.requireAdmin();
        String safeSessionId = InputValidator.requireNonBlank(sessionId, "会话ID");
        Long userId = StpUtils.getUserId();
        AnalysisVerificationRunCoordinator.RunResult result = runCoordinator.retrySession(userId, safeSessionId);
        requireCompleted(result);
        if (result.processed() != 1) {
            throw new BusinessException(ResultCode.CONFLICT, "验证记录已变化，请刷新后查看");
        }
        AnalysisVerificationVO verification = verificationService.getBySessionId(userId, safeSessionId);
        if (verification == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "验证记录不存在或无权限访问");
        }
        return Result.success(verification);
    }

    private void requireCompleted(AnalysisVerificationRunCoordinator.RunResult result) {
        if (!result.acquired()) {
            throw new BusinessException(ResultCode.CONFLICT, "验证任务正在其他实例执行");
        }
        if (result.outcome() == AnalysisVerificationRunCoordinator.RunOutcome.LEASE_LOST) {
            throw new BusinessException(ResultCode.CONFLICT, "验证任务租约已失效，本批次已停止；已保存结果保留");
        }
    }

    @GetMapping("/review/{stockCode}")
    public Result<AnalysisReviewVO> getReview(
            @PathVariable String stockCode,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startTime,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endTime,
            @RequestParam(required = false) Long strategyId,
            @RequestParam(required = false) String stance,
            @RequestParam(required = false) String verificationStatus,
            @RequestParam(required = false, defaultValue = "240") int klineDays) {
        Long userId = StpUtils.getUserId();
        LocalDateTime startDateTime = startTime == null ? null : startTime.atStartOfDay();
        LocalDateTime endDateTime = endTime == null ? null : endTime.atTime(LocalTime.MAX);
        int safeKlineDays = Math.clamp(klineDays, MIN_REVIEW_KLINE_DAYS, MAX_REVIEW_KLINE_DAYS);
        return Result.success(reviewService.getReview(new AnalysisReviewService.AnalysisReviewQuery(
                userId, stockCode, startDateTime, endDateTime,
                strategyId, stance, verificationStatus, safeKlineDays)));
    }
}
