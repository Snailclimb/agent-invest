package com.agentinvest.analysis.verification;

import com.agentinvest.analysis.verification.entity.AnalysisVerdictEntity;
import com.agentinvest.analysis.verification.entity.AnalysisVerificationEntity;
import com.agentinvest.analysis.verification.mapper.AnalysisVerdictMapper;
import com.agentinvest.analysis.verification.mapper.AnalysisVerificationMapper;
import com.agentinvest.market.MarketDataService;
import com.agentinvest.market.kline.KLineQueryResult;
import com.stock.crawler.model.KLineData;
import com.stock.crawler.model.PriceAdjustment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AnalysisVerificationRunSafetyTest {
    private final AnalysisVerificationMapper results = mock(AnalysisVerificationMapper.class);
    private final AnalysisVerdictMapper verdicts = mock(AnalysisVerdictMapper.class);
    private final MarketDataService market = mock(MarketDataService.class);
    private final AnalysisVerificationService service = new AnalysisVerificationService(results, verdicts, market);
    private final VerificationRunControl control = new VerificationRunControl();

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(service, "benchmarkStockCode", "sh000300");
        ReflectionTestUtils.setField(service, "maxKlineLookbackDays", 365);
        var pending = AnalysisVerificationEntity.builder().id(1L).verdictId(1L).version(7L)
                .status("PENDING").verifyAt(LocalDateTime.now().minusDays(1)).build();
        var next = AnalysisVerificationEntity.builder().id(2L).verdictId(2L).version(8L)
                .status("PENDING").verifyAt(LocalDateTime.now().minusDays(1)).build();
        when(results.selectList(any())).thenReturn(List.of(pending, next));
        when(verdicts.selectByIds(any())).thenReturn(List.of(verdict(1L, "sh600519"), verdict(2L, "sh600000")));
        when(market.getUnadjustedKLineDataResult(anyString(), eq("day"), anyInt())).thenReturn(bars());
        when(results.updateResultIfCurrent(any(), any(), any())).thenReturn(1);
    }

    @Test
    void invalidBatchDoesNotLoadTasksOrMarketData() {
        control.invalidate();
        assertThat(service.verifyDueItems(100, control).processed()).isZero();
        verifyNoInteractions(results, verdicts, market);
    }

    @ParameterizedTest
    @ValueSource(strings = {"stock-return", "stock-throw", "benchmark-return", "benchmark-throw"})
    void lossDuringMarketCallStopsWritesAndNextRecord(String phase) {
        String code = phase.startsWith("stock") ? "sh600519" : "sh000300";
        when(market.getUnadjustedKLineDataResult(eq(code), eq("day"), anyInt())).thenAnswer(inv -> {
            control.invalidate();
            if (phase.endsWith("throw")) throw new IllegalStateException("provider failed after lease loss");
            return bars();
        });
        var result = service.verifyDueItems(100, control);
        assertThat(result.processed()).isZero();
        assertThat(result.stale()).isZero();
        verify(results, never()).updateResultIfCurrent(any(), any(), any());
        verify(market, never()).getUnadjustedKLineDataResult(eq("sh600000"), anyString(), anyInt());
        if (phase.startsWith("stock")) verify(market, never()).getUnadjustedKLineDataResult(eq("sh000300"), anyString(), anyInt());
    }

    @Test
    void zeroRowUpdateIsStaleAndIsNeverRetriedAsFailure() {
        when(results.updateResultIfCurrent(any(), any(), any())).thenReturn(0);
        var result = service.verifyDueItems(100, control);
        assertThat(result.processed()).isZero();
        assertThat(result.stale()).isEqualTo(2);
        verify(results).updateResultIfCurrent(argThat(v -> v.getId() == 1L && "VERIFIED".equals(v.getStatus())), eq("PENDING"), eq(7L));
        verify(results).updateResultIfCurrent(argThat(v -> v.getId() == 2L && "VERIFIED".equals(v.getStatus())), eq("PENDING"), eq(8L));
        verify(results, never()).updateById(any(AnalysisVerificationEntity.class));
    }

    @Test
    void databaseFailureDoesNotTriggerSecondFailureWrite() {
        when(results.updateResultIfCurrent(any(), any(), any())).thenThrow(new IllegalStateException("db error"));
        assertThatThrownBy(() -> service.verifyDueItems(100, control)).hasMessage("db error");
        verify(results).updateResultIfCurrent(any(), eq("PENDING"), eq(7L));
        verify(results, never()).updateById(any(AnalysisVerificationEntity.class));
        verify(market, never()).getUnadjustedKLineDataResult(eq("sh600000"), anyString(), anyInt());
    }

    @Test
    void businessFailureUsesSameOriginalSnapshotGuard() {
        when(verdicts.selectByIds(any())).thenReturn(List.of());
        var result = service.verifyDueItems(100, control);
        assertThat(result.processed()).isEqualTo(2);
        verify(results).updateResultIfCurrent(argThat(v -> v.getId() == 1L && "FAILED".equals(v.getStatus())), eq("PENDING"), eq(7L));
        verify(results).updateResultIfCurrent(argThat(v -> v.getId() == 2L && "FAILED".equals(v.getStatus())), eq("PENDING"), eq(8L));
        verifyNoInteractions(market);
    }

    private AnalysisVerdictEntity verdict(long id, String stock) {
        return AnalysisVerdictEntity.builder().id(id).stockCode(stock).horizonDays(1).extractionStatus("SUCCESS").stance("BULLISH")
                .entryPrice(BigDecimal.TEN).createdAt(LocalDateTime.of(2026, 1, 5, 12, 0)).build();
    }

    private KLineQueryResult bars() {
        var bar = new KLineData();
        bar.setAdjustment(PriceAdjustment.UNADJUSTED);
        bar.setDate(LocalDate.of(2026, 1, 6));
        bar.setClose(BigDecimal.valueOf(12));
        bar.setHigh(bar.getClose());
        bar.setLow(bar.getClose());
        return KLineQueryResult.fresh(List.of(bar), "test");
    }
}
