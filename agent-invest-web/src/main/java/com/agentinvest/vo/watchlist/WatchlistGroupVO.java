package com.agentinvest.vo.watchlist;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 自选股分组视图对象
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WatchlistGroupVO {
    
    private Long id;
    
    private String groupName;
    
    private Integer sortOrder;
    
    private LocalDateTime createdAt;
}
