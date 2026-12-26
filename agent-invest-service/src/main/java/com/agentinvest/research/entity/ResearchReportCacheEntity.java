package com.agentinvest.research.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("research_report_cache")
public class ResearchReportCacheEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String stockCode;

    private String stockName;

    private String source;

    private String title;

    private String summary;

    private String url;

    private LocalDateTime publishedAt;

    private LocalDateTime fetchedAt;

    private String contentHash;

    private String rawPayload;
}
