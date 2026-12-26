package com.agentinvest.market.mapper;

import com.agentinvest.market.MarketDataService;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface StockBasicQueryMapper {

    List<MarketDataService.StockBasicRow> searchStocks(
            @Param("likeKeyword") String likeKeyword,
            @Param("normalizedKeyword") String normalizedKeyword,
            @Param("tsCodePrefix") String tsCodePrefix
    );
}
