package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertDeliveryLogEntity;
import com.agentinvest.alert.mapper.AlertDeliveryLogMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class AlertDeliveryLogService extends ServiceImpl<AlertDeliveryLogMapper, AlertDeliveryLogEntity> {

    /** Returns channels whose latest persisted attempt failed. */
    public Set<String> listFailedChannelIds(Long eventId) {
        return loadChannelDeliveryState(eventId).latestFailedChannelIds();
    }

    /** 一次读取该事件的投递日志：出现过成功的渠道，以及最新一次尝试失败的渠道。 */
    public ChannelDeliveryState loadChannelDeliveryState(Long eventId) {
        if (eventId == null) {
            return ChannelDeliveryState.EMPTY;
        }
        List<AlertDeliveryLogEntity> logs = list(
                new LambdaQueryWrapper<AlertDeliveryLogEntity>()
                        .eq(AlertDeliveryLogEntity::getEventId, eventId)
                        .orderByAsc(AlertDeliveryLogEntity::getId));
        return resolveChannelDeliveryState(logs);
    }

    /**
     * 按日志 ID 升序折叠各渠道状态：SENT 只要出现过就算已成功，FAILED 只看最新一条。
     * 日志需按 ID 升序传入。
     */
    static ChannelDeliveryState resolveChannelDeliveryState(List<AlertDeliveryLogEntity> logs) {
        Set<String> sentChannelIds = new LinkedHashSet<>();
        Map<String, String> latestStatusByChannel = new LinkedHashMap<>();
        for (AlertDeliveryLogEntity log : logs) {
            if (log.getChannelId() == null || log.getChannelId().isBlank()) {
                continue;
            }
            if ("SENT".equals(log.getStatus())) {
                sentChannelIds.add(log.getChannelId());
            }
            latestStatusByChannel.put(log.getChannelId(), log.getStatus());
        }
        Set<String> latestFailedChannelIds = new LinkedHashSet<>();
        latestStatusByChannel.forEach((channelId, status) -> {
            if ("FAILED".equals(status)) {
                latestFailedChannelIds.add(channelId);
            }
        });
        return new ChannelDeliveryState(sentChannelIds, latestFailedChannelIds);
    }

    /**
     * 某事件各渠道的持久化投递状态。
     *
     * @param sentChannelIds 出现过 SENT 的渠道
     * @param latestFailedChannelIds 最新一条日志为 FAILED 的渠道
     */
    public record ChannelDeliveryState(Set<String> sentChannelIds, Set<String> latestFailedChannelIds) {
        public static final ChannelDeliveryState EMPTY = new ChannelDeliveryState(Set.of(), Set.of());

        public ChannelDeliveryState {
            sentChannelIds = Set.copyOf(sentChannelIds);
            latestFailedChannelIds = Set.copyOf(latestFailedChannelIds);
        }
    }
}
