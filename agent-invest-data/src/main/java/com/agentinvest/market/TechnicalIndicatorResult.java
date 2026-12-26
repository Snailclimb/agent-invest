package com.agentinvest.market;

import com.stock.crawler.model.TechnicalIndicators;

import java.time.LocalDate;

/**
 * 技术指标计算结果，显式区分无数据、样本不足和计算失败。
 */
public record TechnicalIndicatorResult(
        TechnicalIndicators indicators,
        Status status,
        int requestedBars,
        int actualBars,
        int requiredBars,
        boolean stale,
        String source,
        LocalDate asOf
) {

    public TechnicalIndicatorResult {
        indicators = copyIndicators(indicators);
    }

    @Override
    public TechnicalIndicators indicators() {
        return copyIndicators(indicators);
    }

    private static TechnicalIndicators copyIndicators(TechnicalIndicators source) {
        if (source == null) return null;
        TechnicalIndicators copy = TechnicalIndicators.builder()
                .code(source.getCode()).date(source.getDate())
                .ma5(source.getMa5()).ma10(source.getMa10()).ma20(source.getMa20()).ma60(source.getMa60())
                .macdDif(source.getMacdDif()).macdDea(source.getMacdDea()).macdHistogram(source.getMacdHistogram())
                .rsi6(source.getRsi6()).rsi12(source.getRsi12()).rsi24(source.getRsi24())
                .kdjK(source.getKdjK()).kdjD(source.getKdjD()).kdjJ(source.getKdjJ())
                .bollUpper(source.getBollUpper()).bollMiddle(source.getBollMiddle()).bollLower(source.getBollLower())
                .volumeMa5(source.getVolumeMa5()).volumeMa10(source.getVolumeMa10()).build();
        copy.setTrend(source.getTrend());
        copy.setMacdSignal(source.getMacdSignal());
        copy.setRsiSignal(source.getRsiSignal());
        copy.setAdjustment(source.getAdjustment());
        copy.setVolumeUnit(source.getVolumeUnit());
        return copy;
    }

    public enum Status {
        SUCCESS,
        NO_DATA,
        INSUFFICIENT_DATA,
        CALCULATION_FAILED
    }

    public static TechnicalIndicatorResult success(
            TechnicalIndicators indicators,
            int requestedBars,
            int actualBars,
            int requiredBars,
            boolean stale,
            String source,
            LocalDate asOf) {
        return new TechnicalIndicatorResult(
                indicators,
                Status.SUCCESS,
                requestedBars,
                actualBars,
                requiredBars,
                stale,
                source,
                asOf);
    }

    public static TechnicalIndicatorResult noData(
            int requestedBars,
            int requiredBars,
            boolean stale,
            String source,
            LocalDate asOf) {
        return new TechnicalIndicatorResult(
                null,
                Status.NO_DATA,
                requestedBars,
                0,
                requiredBars,
                stale,
                source,
                asOf);
    }

    public static TechnicalIndicatorResult insufficient(
            int requestedBars,
            int actualBars,
            int requiredBars,
            boolean stale,
            String source,
            LocalDate asOf) {
        return new TechnicalIndicatorResult(
                null,
                Status.INSUFFICIENT_DATA,
                requestedBars,
                actualBars,
                requiredBars,
                stale,
                source,
                asOf);
    }

    public static TechnicalIndicatorResult calculationFailed(
            int requestedBars,
            int actualBars,
            int requiredBars,
            boolean stale,
            String source,
            LocalDate asOf) {
        return new TechnicalIndicatorResult(
                null,
                Status.CALCULATION_FAILED,
                requestedBars,
                actualBars,
                requiredBars,
                stale,
                source,
                asOf);
    }
}
