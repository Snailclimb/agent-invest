package com.agentinvest.alert.mapper;

import com.agentinvest.alert.entity.AlertEventEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface AlertEventMapper extends BaseMapper<AlertEventEntity> {

    List<AlertEventEntity> selectRecentByUserId(
            @Param("userId") Long userId, @Param("limit") int limit);

    int deleteOwnedById(@Param("userId") Long userId, @Param("eventId") Long eventId);
}
