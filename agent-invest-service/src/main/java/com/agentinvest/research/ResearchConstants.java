package com.agentinvest.research;

/**
 * 稡块内常量：研报数据抓取与时效计算专用常量
 */
public final class ResearchConstants {

    private ResearchConstants() {
    }

    // ==================== 抓取数量限制 ====================

    public static final int FIXED_SOURCE_LIMIT = 30;

    public static final int WEB_SEARCH_LIMIT = 12;

    public static final int SNAPSHOT_ITEM_LIMIT = 20;

    // ==================== 数据源标识 ====================

    public static final String SOURCE_FIXED = "FIXED_SOURCE";

    public static final String SOURCE_DOMESTIC_WEB = "DOMESTIC_WEB";

    // ==================== 时效等级 ====================

    public static final String FRESHNESS_HIGH = "HIGH";

    public static final String FRESHNESS_MEDIUM = "MEDIUM";

    public static final String FRESHNESS_LOW = "LOW";

    public static final String FRESHNESS_UNKNOWN = "UNKNOWN";
}
