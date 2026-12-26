package com.agentinvest.market.kline;

import com.stock.crawler.model.KLineData;
import java.time.Instant;
import java.util.List;

/** 缓存保留原始来源与实际抓取时间；读取缓存不得刷新 fetchedAt。 */
public record KLineCacheEntry(List<KLineData> data, String source, Instant fetchedAt) {
    public KLineCacheEntry {
        data = copyRows(data);
    }

    @Override
    public List<KLineData> data() {
        return copyRows(data);
    }

    private static List<KLineData> copyRows(List<KLineData> rows) {
        if (rows == null) return null;
        return rows.stream().map(row -> row == null ? null : KLineData.builder()
                .code(row.getCode()).date(row.getDate()).period(row.getPeriod())
                .open(row.getOpen()).high(row.getHigh()).low(row.getLow()).close(row.getClose())
                .volume(row.getVolume()).amount(row.getAmount())
                .changePercent(row.getChangePercent()).turnoverRate(row.getTurnoverRate())
                .adjustment(row.getAdjustment()).volumeUnit(row.getVolumeUnit()).build()).toList();
    }
}
