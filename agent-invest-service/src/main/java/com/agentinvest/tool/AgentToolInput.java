package com.agentinvest.tool;

import java.util.regex.Pattern;

/**
 * 内置 Agent 工具的共享输入契约。
 */
public final class AgentToolInput {

    private static final Pattern STOCK_CODE = Pattern.compile(
            "^(?:[sS][hH]|[sS][zZ])?\\d{6}$");

    private AgentToolInput() {
    }

    public static boolean isValidStockCode(String stockCode) {
        return stockCode != null && STOCK_CODE.matcher(stockCode.trim()).matches();
    }
}
