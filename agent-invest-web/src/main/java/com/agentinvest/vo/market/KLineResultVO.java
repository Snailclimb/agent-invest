package com.agentinvest.vo.market;

import com.agentinvest.market.kline.KLineQueryResult;
import com.stock.crawler.model.KLineData;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** 图表读取契约。日期是柱的标记日期，不等于该柱的起始交易日。 */
public record KLineResultVO(
        String code, String period, List<Bar> data, String outcome, boolean stale,
        String source, Instant fetchedAt, String cacheTier, String fallbackReason,
        int requestedBars, int returnedBars, LocalDate firstBarDate, LocalDate lastBarDate,
        String coverage, String adjustment, String volumeUnit, String failureReason, Instant retryAt) {

    public KLineResultVO {
        data = data == null ? null : List.copyOf(data);
    }

    public static KLineResultVO from(String code, String period, int requestedBars, KLineQueryResult result) {
        List<Bar> bars = result.data().stream().map(Bar::from).toList();
        return new KLineResultVO(code, period, bars, result.outcome(), result.stale(), result.source(),
                result.fetchedAt(), result.cacheTier(), result.fallbackReason(), requestedBars, bars.size(),
                bars.isEmpty() ? null : bars.getFirst().date(), result.asOf(),
                bars.isEmpty() ? "EMPTY" : bars.size() < requestedBars ? "PARTIAL" : "WINDOW",
                result.adjustment().name(), result.volumeUnit().name(), result.failureReason(), result.retryAt());
    }

    public record Bar(LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low,
                      BigDecimal close, Long volume, BigDecimal amount,
                      BigDecimal changePercent, BigDecimal turnoverRate) {
        private static Bar from(KLineData row) {
            return new Bar(row.getDate(), row.getOpen(), row.getHigh(), row.getLow(), row.getClose(),
                    row.getVolume(), row.getAmount(), row.getChangePercent(), row.getTurnoverRate());
        }
    }
}
