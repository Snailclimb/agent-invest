package com.agentinvest.research.workbench;

/** 进行中数据源请求的合并键。 */
public record SourceRequestKey(String sourceName, String stockCode, Integer limit) {}
