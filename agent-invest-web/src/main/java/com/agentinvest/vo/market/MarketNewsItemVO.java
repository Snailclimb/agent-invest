package com.agentinvest.vo.market;

/** 总览新闻条目；全部字段为不可变值，保持现有 JSON 字段名。 */
public record MarketNewsItemVO(String title, String content, String time, String url, String source) {}
