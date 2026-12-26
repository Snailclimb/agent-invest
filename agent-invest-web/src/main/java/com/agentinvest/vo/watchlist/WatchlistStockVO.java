package com.agentinvest.vo.watchlist;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 自选股视图对象
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WatchlistStockVO {
    
    private Long id;
    
    private Long groupId;
    
    private String stockCode;
    
    private String stockName;
    
    private String notes;
    
    private BigDecimal costPrice;
    
    private Long volume;
    
    private BigDecimal alertChangePercent;
    
    private BigDecimal alertPrice;
    
    private LocalDateTime addedAt;
}
