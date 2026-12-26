package com.agentinvest.alert;

import com.agentinvest.alert.entity.AlertEventEntity;
import com.agentinvest.alert.mapper.AlertEventMapper;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class AlertEventService extends ServiceImpl<AlertEventMapper, AlertEventEntity> {

    public List<AlertEventEntity> listRecent(Long userId, int limit) {
        return baseMapper.selectRecentByUserId(userId, Math.clamp(limit, 1, 10));
    }

    public void deleteOwnedEvent(Long eventId, Long userId) {
        if (baseMapper.deleteOwnedById(userId, eventId) == 0) {
            throw new BusinessException(ResultCode.NOT_FOUND, "通知记录不存在");
        }
    }

    public List<AlertEventEntity> listPendingFirstDeliveries(int limit) {
        return list(new LambdaQueryWrapper<AlertEventEntity>()
                .eq(AlertEventEntity::getInitialDeliveryPending, true)
                .orderByAsc(AlertEventEntity::getId)
                .last("LIMIT " + Math.clamp(limit, 1, 500)));
    }

    public boolean lockDeliveryAttempt(AlertEventEntity event) {
        return getOne(new LambdaQueryWrapper<AlertEventEntity>()
                .select(AlertEventEntity::getId)
                .eq(AlertEventEntity::getId, event.getId())
                .eq(AlertEventEntity::getInitialDeliveryPending, false)
                .eq(AlertEventEntity::getDelivered, false)
                .eq(AlertEventEntity::getDeliveryRetryable, true)
                .eq(AlertEventEntity::getDeliveryRetryCount, event.getDeliveryRetryCount())
                .last("FOR UPDATE")) != null;
    }

    public List<AlertEventEntity> listDueDeliveryRetries(
            LocalDateTime now,
            LocalDateTime initialAttemptCutoff,
            int maxRedeliveryAttempts,
            int batchSize) {
        int safeMaxRedeliveryAttempts = Math.max(maxRedeliveryAttempts, 1);
        int safeBatchSize = Math.clamp(batchSize, 1, 500);
        return list(new LambdaQueryWrapper<AlertEventEntity>()
                .isNotNull(AlertEventEntity::getRuleId)
                .eq(AlertEventEntity::getInitialDeliveryPending, false)
                .eq(AlertEventEntity::getDelivered, false)
                .eq(AlertEventEntity::getDeliveryRetryable, true)
                .lt(AlertEventEntity::getDeliveryRetryCount, safeMaxRedeliveryAttempts)
                .and(wrapper -> wrapper
                        .le(AlertEventEntity::getNextDeliveryRetryAt, now)
                        .or(nested -> nested
                                .isNull(AlertEventEntity::getNextDeliveryRetryAt)
                                .le(AlertEventEntity::getCreatedAt, initialAttemptCutoff)))
                .orderByAsc(AlertEventEntity::getCreatedAt)
                .last("LIMIT " + safeBatchSize));
    }

    /**
     * 原子声明一次补偿并在分发前递增次数。
     * 如果进程在声明后、实际分发前退出，本次补偿机会仍会被计入上限。
     */
    public boolean claimDeliveryRetry(
            AlertEventEntity event, LocalDateTime leaseUntil, int maxRedeliveryAttempts) {
        int retryCount = event.getDeliveryRetryCount() == null ? 0 : event.getDeliveryRetryCount();
        if (!Boolean.TRUE.equals(event.getDeliveryRetryable())
                || Boolean.TRUE.equals(event.getDelivered())
                || retryCount >= Math.max(maxRedeliveryAttempts, 1)) {
            return false;
        }

        boolean first = Boolean.TRUE.equals(event.getInitialDeliveryPending());
        int claimedCount = first ? retryCount : retryCount + 1;
        LambdaUpdateWrapper<AlertEventEntity> wrapper = new LambdaUpdateWrapper<AlertEventEntity>()
                .eq(AlertEventEntity::getId, event.getId())
                .eq(AlertEventEntity::getDelivered, false)
                .eq(AlertEventEntity::getDeliveryRetryable, true)
                .eq(AlertEventEntity::getDeliveryRetryCount, retryCount)
                .eq(AlertEventEntity::getInitialDeliveryPending, first)
                .set(AlertEventEntity::getInitialDeliveryPending, false)
                .set(AlertEventEntity::getDeliveryRetryCount, claimedCount)
                .set(AlertEventEntity::getNextDeliveryRetryAt, leaseUntil);
        if (event.getNextDeliveryRetryAt() == null) {
            wrapper.isNull(AlertEventEntity::getNextDeliveryRetryAt);
        } else {
            wrapper.eq(AlertEventEntity::getNextDeliveryRetryAt, event.getNextDeliveryRetryAt());
        }

        boolean claimed = update(wrapper);
        if (claimed) {
            event.setInitialDeliveryPending(false);
            event.setDeliveryRetryCount(claimedCount);
            event.setNextDeliveryRetryAt(leaseUntil);
        }
        return claimed;
    }

    public boolean rescheduleDeliveryRetry(
            AlertEventEntity event, LocalDateTime nextRetryAt, boolean retryable) {
        boolean updated = update(new LambdaUpdateWrapper<AlertEventEntity>()
                .eq(AlertEventEntity::getId, event.getId())
                .eq(AlertEventEntity::getDelivered, false)
                .eq(AlertEventEntity::getDeliveryRetryCount, event.getDeliveryRetryCount())
                .set(AlertEventEntity::getDeliveryRetryable, retryable)
                .set(AlertEventEntity::getNextDeliveryRetryAt, nextRetryAt));
        if (updated) {
            event.setDeliveryRetryable(retryable);
            event.setNextDeliveryRetryAt(nextRetryAt);
        }
        return updated;
    }
}
