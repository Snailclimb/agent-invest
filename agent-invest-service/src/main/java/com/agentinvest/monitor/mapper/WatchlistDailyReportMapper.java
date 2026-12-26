package com.agentinvest.monitor.mapper;

import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.List;

public interface WatchlistDailyReportMapper {

    /**
     * 每个代码至多返回一行：该用户该股票最近一条观点，以及归属匹配（verdict_id、user_id、session_id）
     * 的验证结果。没有观点的代码不返回行；没有验证记录时 verificationStatus、returnPct 为 null。
     * codes 不能为空，由调用方保证。
     */
    List<LatestView> selectLatestViews(@Param("userId") Long userId, @Param("codes") List<String> codes);

    record LatestView(
            String stockCode,
            String stance,
            String action,
            String verificationStatus,
            BigDecimal returnPct
    ) {}
}
