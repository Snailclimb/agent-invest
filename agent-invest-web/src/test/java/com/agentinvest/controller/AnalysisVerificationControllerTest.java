package com.agentinvest.controller;

import com.agentinvest.analysis.verification.AnalysisReviewService;
import com.agentinvest.analysis.verification.AnalysisVerificationRunCoordinator;
import com.agentinvest.analysis.verification.AnalysisVerificationService;
import com.agentinvest.analysis.verification.vo.AnalysisReviewVO;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationFailureDiagnosticsVO;
import com.agentinvest.analysis.verification.vo.AnalysisVerificationVO;
import com.agentinvest.common.util.StpUtils;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AnalysisVerificationControllerTest {

    @Test
    void runVerification_requiresAdminBeforeStartingGlobalBatch() {
        AnalysisVerificationService verificationService = mock(AnalysisVerificationService.class);
        AnalysisVerificationRunCoordinator runCoordinator = mock(AnalysisVerificationRunCoordinator.class);
        org.mockito.Mockito.when(runCoordinator.run(100))
                .thenReturn(new AnalysisVerificationRunCoordinator.RunResult(AnalysisVerificationRunCoordinator.RunOutcome.COMPLETED, 4, 0));
        AnalysisVerificationController controller = new AnalysisVerificationController(
                verificationService,
                mock(AnalysisReviewService.class),
                runCoordinator);

        try (var stp = mockStatic(StpUtils.class)) {
            controller.runVerification();

            stp.verify(StpUtils::requireAdmin);
        }
        verify(runCoordinator).run(100);
    }

    @Test
    void retryUsesCurrentUserAndReturnsTheCurrentFailureDiagnostics() throws Exception {
        var service = mock(AnalysisVerificationService.class);
        var coordinator = mock(AnalysisVerificationRunCoordinator.class);
        var controller = new AnalysisVerificationController(service, mock(AnalysisReviewService.class), coordinator);
        when(coordinator.retrySession(42L, "session")).thenReturn(
                new AnalysisVerificationRunCoordinator.RunResult(
                        AnalysisVerificationRunCoordinator.RunOutcome.COMPLETED, 1, 0));
        when(service.getBySessionId(42L, "session")).thenReturn(AnalysisVerificationVO.builder()
                .status("FAILED")
                .failureDiagnostics(new AnalysisVerificationFailureDiagnosticsVO(
                        "rate_limited", "BaiduKLine", "upstream_cooldown",
                        Instant.parse("2026-10-01T02:00:00Z"), Instant.parse("2026-10-02T02:00:00Z"),
                        Instant.parse("2026-10-02T02:01:00Z")))
                .build());
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            mockMvc.perform(post("/api/analysis/verification/session/session/retry"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("FAILED"))
                    .andExpect(jsonPath("$.data.failureDiagnostics.source").value("BaiduKLine"))
                    .andExpect(jsonPath("$.data.failureDiagnostics.reason").value("upstream_cooldown"))
                    .andExpect(jsonPath("$.data.failureDiagnostics.firstFailureAt").value("2026-10-01T02:00:00Z"))
                    .andExpect(jsonPath("$.data.failureDiagnostics.latestFailureAt").value("2026-10-02T02:00:00Z"))
                    .andExpect(jsonPath("$.data.failureDiagnostics.suggestedRetryAt").value("2026-10-02T02:01:00Z"));
            stp.verify(StpUtils::requireAdmin);
        }
    }

    @Test
    void retryRejectsNonAdministratorBeforeAcquiringLease() {
        var coordinator = mock(AnalysisVerificationRunCoordinator.class);
        var controller = new AnalysisVerificationController(mock(AnalysisVerificationService.class),
                mock(AnalysisReviewService.class), coordinator);
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::requireAdmin).thenThrow(new IllegalStateException("admin required"));
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> controller.retrySession("session"))
                    .hasMessage("admin required");
            org.mockito.Mockito.verifyNoInteractions(coordinator);
        }
    }

    @Test
    void getReview_bindsDateOnlyRangeToInclusiveDayBoundaries() throws Exception {
        AnalysisReviewService reviewService = mock(AnalysisReviewService.class);
        when(reviewService.getReview(any())).thenReturn(AnalysisReviewVO.builder().build());
        AnalysisVerificationController controller = new AnalysisVerificationController(
                mock(AnalysisVerificationService.class),
                reviewService,
                mock(AnalysisVerificationRunCoordinator.class));
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);

            mockMvc.perform(get("/api/analysis/verification/review/600000")
                            .param("startTime", "2026-07-01")
                            .param("endTime", "2026-07-31"))
                    .andExpect(status().isOk());
        }

        ArgumentCaptor<AnalysisReviewService.AnalysisReviewQuery> query =
                ArgumentCaptor.forClass(AnalysisReviewService.AnalysisReviewQuery.class);
        verify(reviewService).getReview(query.capture());
        assertThat(query.getValue().startTime())
                .isEqualTo(LocalDate.of(2026, 7, 1).atStartOfDay());
        assertThat(query.getValue().endTime())
                .isEqualTo(LocalDate.of(2026, 7, 31).atTime(LocalTime.MAX));
    }

    @Test
    void getReview_clampsKlineDaysToSupportedRange() throws Exception {
        AnalysisReviewService reviewService = mock(AnalysisReviewService.class);
        when(reviewService.getReview(any())).thenReturn(AnalysisReviewVO.builder().build());
        AnalysisVerificationController controller = new AnalysisVerificationController(
                mock(AnalysisVerificationService.class),
                reviewService,
                mock(AnalysisVerificationRunCoordinator.class));
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);

            mockMvc.perform(get("/api/analysis/verification/review/600000")
                            .param("klineDays", "-1"))
                    .andExpect(status().isOk());
            mockMvc.perform(get("/api/analysis/verification/review/600000")
                            .param("klineDays", "10000"))
                    .andExpect(status().isOk());
        }

        ArgumentCaptor<AnalysisReviewService.AnalysisReviewQuery> query =
                ArgumentCaptor.forClass(AnalysisReviewService.AnalysisReviewQuery.class);
        verify(reviewService, org.mockito.Mockito.times(2)).getReview(query.capture());
        assertThat(query.getAllValues())
                .extracting(AnalysisReviewService.AnalysisReviewQuery::klineDays)
                .containsExactly(30, 500);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = AnalysisVerificationRunCoordinator.RunOutcome.class,
            names = {"LEASE_UNAVAILABLE", "LEASE_LOST"})
    void runDoesNotReportSuccessWhenLeaseUnavailableOrLost(AnalysisVerificationRunCoordinator.RunOutcome outcome) {
        var coordinator = mock(AnalysisVerificationRunCoordinator.class);
        when(coordinator.run(100)).thenReturn(new AnalysisVerificationRunCoordinator.RunResult(outcome, 2, 0));
        var controller = new AnalysisVerificationController(mock(AnalysisVerificationService.class),
                mock(AnalysisReviewService.class), coordinator);
        try (var stp = mockStatic(StpUtils.class)) {
            org.assertj.core.api.Assertions.assertThatThrownBy(controller::runVerification)
                    .isInstanceOf(com.agentinvest.common.exception.BusinessException.class)
                    .hasMessageContaining(outcome == AnalysisVerificationRunCoordinator.RunOutcome.LEASE_LOST
                            ? "租约已失效" : "其他实例");
            stp.verify(StpUtils::requireAdmin);
        }
    }

    @Test
    void nonAdminCannotStartVerification() {
        var coordinator = mock(AnalysisVerificationRunCoordinator.class);
        var controller = new AnalysisVerificationController(mock(AnalysisVerificationService.class),
                mock(AnalysisReviewService.class), coordinator);
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::requireAdmin).thenThrow(new IllegalStateException("admin required"));
            org.assertj.core.api.Assertions.assertThatThrownBy(controller::runVerification).hasMessage("admin required");
            org.mockito.Mockito.verifyNoInteractions(coordinator);
        }
    }

}
