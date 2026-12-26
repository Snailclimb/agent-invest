package com.agentinvest.research.mapper;

import com.agentinvest.research.entity.ResearchReportCacheEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface ResearchReportCacheMapper extends BaseMapper<ResearchReportCacheEntity> {

    int upsert(
            @Param("stockCode") String stockCode,
            @Param("stockName") String stockName,
            @Param("source") String source,
            @Param("title") String title,
            @Param("summary") String summary,
            @Param("url") String url,
            @Param("publishedAt") LocalDateTime publishedAt,
            @Param("fetchedAt") LocalDateTime fetchedAt,
            @Param("contentHash") String contentHash,
            @Param("rawPayload") String rawPayload
    );

    int upsertBatch(@Param("list") List<ResearchReportCacheEntity> list);

    List<ResearchReportCacheEntity> listRecentByStockCode(
            @Param("stockCode") String stockCode,
            @Param("limit") Integer limit
    );
}
