package com.agentinvest.news;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 资讯搜索结果条目
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NewsSearchResult {

    /** 标题 */
    private String title;

    /** 摘要/内容 */
    private String snippet;

    /** 原文链接 */
    private String url;

    /** 来源 */
    private String source;

    /** 发布时间 */
    private String publishDate;

    /** 数据来源提供商（bocha / tavily / deepseek） */
    private String provider;
}
