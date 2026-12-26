package com.agentinvest.sentiment.model;

/** 最佳努力缓存预热的来源结果；合法空数据与抓取失败必须区分。 */
public record SentimentPrefetchResult(SourceStatus research, SourceStatus guba) {
    public enum SourceStatus {
        CACHED, FETCHED, PARTIAL, FAILED, CACHE_FAILED, TIMED_OUT, INTERRUPTED;

        public boolean successful() {
            return this == CACHED || this == FETCHED;
        }
    }

    public enum Outcome { COMPLETED, PARTIAL, FAILED }

    public Outcome outcome() {
        if (research.successful() && guba.successful()) return Outcome.COMPLETED;
        if (research.successful() || guba.successful() || research == SourceStatus.PARTIAL || guba == SourceStatus.PARTIAL) {
            return Outcome.PARTIAL;
        }
        return Outcome.FAILED;
    }
}
