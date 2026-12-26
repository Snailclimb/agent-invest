package com.agentinvest.watchlist.mapper;

import com.agentinvest.watchlist.entity.WatchlistStock;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.List;

public interface WatchlistStockMapper extends BaseMapper<WatchlistStock> {

    @Update("UPDATE watchlist_stock SET stock_name = #{name} WHERE id = #{id} AND stock_name = #{oldName}")
    int repairName(@Param("id") Long id, @Param("oldName") String oldName, @Param("name") String name);

    List<WatchlistStock> selectAllByUserId(@Param("userId") Long userId);
}
