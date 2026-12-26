package com.agentinvest.watchlist.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 自选股实体
 */
@Data
@TableName("watchlist_stock")
public class WatchlistStock {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long groupId;

    private String stockCode;

    private String stockName;

    private String notes;

    private BigDecimal costPrice;

    private Long volume;

    private BigDecimal alertChangePercent;

    private BigDecimal alertPrice;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime addedAt;
}
