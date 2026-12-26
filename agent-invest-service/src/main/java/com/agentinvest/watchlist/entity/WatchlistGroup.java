package com.agentinvest.watchlist.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 自选股分组实体
 */
@Data
@TableName("watchlist_group")
public class WatchlistGroup {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String groupName;

    private Integer sortOrder;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
