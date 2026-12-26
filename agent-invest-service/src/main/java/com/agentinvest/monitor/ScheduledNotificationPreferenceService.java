package com.agentinvest.monitor;

import com.agentinvest.monitor.entity.ScheduledNotificationPreferenceEntity;
import com.agentinvest.monitor.mapper.ScheduledNotificationPreferenceMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ScheduledNotificationPreferenceService {

    private final ScheduledNotificationPreferenceMapper mapper;

    public boolean isEnabled(Long userId, ScheduledNotificationTask task) {
        ScheduledNotificationPreferenceEntity entity = getByUserAndTask(userId, task);
        return entity == null || Boolean.TRUE.equals(entity.getEnabled());
    }

    @Transactional(rollbackFor = Exception.class)
    public ScheduledNotificationPreferenceEntity setEnabled(
            Long userId,
            ScheduledNotificationTask task,
            boolean enabled) {
        ScheduledNotificationPreferenceEntity existing = getByUserAndTask(userId, task);
        if (existing != null) {
            existing.setEnabled(enabled);
            mapper.updateById(existing);
            return existing;
        }

        ScheduledNotificationPreferenceEntity entity = new ScheduledNotificationPreferenceEntity();
        entity.setUserId(userId);
        entity.setTaskId(task.taskId());
        entity.setEnabled(enabled);
        mapper.insert(entity);
        return entity;
    }

    public Map<ScheduledNotificationTask, Boolean> getPreferences(Long userId) {
        EnumMap<ScheduledNotificationTask, Boolean> preferences =
                new EnumMap<>(ScheduledNotificationTask.class);
        Arrays.stream(ScheduledNotificationTask.values())
                .forEach(task -> preferences.put(task, true));

        List<String> taskIds = Arrays.stream(ScheduledNotificationTask.values())
                .map(ScheduledNotificationTask::taskId)
                .toList();
        List<ScheduledNotificationPreferenceEntity> rows = mapper.selectList(
                new LambdaQueryWrapper<ScheduledNotificationPreferenceEntity>()
                        .eq(ScheduledNotificationPreferenceEntity::getUserId, userId)
                        .in(ScheduledNotificationPreferenceEntity::getTaskId, taskIds));
        for (ScheduledNotificationPreferenceEntity row : rows) {
            ScheduledNotificationTask.fromTaskId(row.getTaskId())
                    .ifPresent(task -> preferences.put(task, Boolean.TRUE.equals(row.getEnabled())));
        }
        return preferences;
    }

    private ScheduledNotificationPreferenceEntity getByUserAndTask(
            Long userId,
            ScheduledNotificationTask task) {
        return mapper.selectOne(new LambdaQueryWrapper<ScheduledNotificationPreferenceEntity>()
                .eq(ScheduledNotificationPreferenceEntity::getUserId, userId)
                .eq(ScheduledNotificationPreferenceEntity::getTaskId, task.taskId())
                .last("LIMIT 1"));
    }
}
