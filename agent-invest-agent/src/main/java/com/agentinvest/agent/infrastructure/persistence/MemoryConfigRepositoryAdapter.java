package com.agentinvest.agent.infrastructure.persistence;

import com.agentinvest.agent.core.model.MemoryConfig;
import com.agentinvest.agent.core.port.MemoryConfigPort;
import com.agentinvest.agent.infrastructure.persistence.entity.MemoryConfigEntity;
import com.agentinvest.agent.infrastructure.persistence.mapper.MemoryConfigMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * memory_config 持久化适配器。
 */
@Component
public class MemoryConfigRepositoryAdapter extends ServiceImpl<MemoryConfigMapper, MemoryConfigEntity>
        implements MemoryConfigPort {

    @Override
    public MemoryConfig findByUserId(Long userId) {
        MemoryConfigEntity entity = getOne(new LambdaQueryWrapper<MemoryConfigEntity>()
                .eq(MemoryConfigEntity::getUserId, userId)
                .last("LIMIT 1"));
        return toModel(entity);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MemoryConfig save(Long userId, MemoryConfig config) {
        MemoryConfigEntity entity = new MemoryConfigEntity();
        entity.setUserId(userId);
        entity.setEnabled(config.getEnabled());
        entity.setSummaryModel(config.getSummaryModel());
        entity.setRecentRoundsKeep(config.getRecentRoundsKeep());
        entity.setCompressionThreshold(config.getCompressionThreshold());
        entity.setMaxKeyFacts(config.getMaxKeyFacts());
        entity.setSummaryMaxLength(config.getSummaryMaxLength());
        entity.setUpdatedAt(LocalDateTime.now());
        saveOrUpdate(entity);
        return toModel(entity);
    }

    private MemoryConfig toModel(MemoryConfigEntity entity) {
        if (entity == null) {
            return null;
        }
        return new MemoryConfig(
                entity.getEnabled(),
                entity.getSummaryModel(),
                entity.getRecentRoundsKeep(),
                entity.getCompressionThreshold(),
                entity.getMaxKeyFacts(),
                entity.getSummaryMaxLength()
        );
    }
}
