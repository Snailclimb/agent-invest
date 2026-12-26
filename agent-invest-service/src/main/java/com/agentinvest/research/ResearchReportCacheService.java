package com.agentinvest.research;

import com.agentinvest.research.entity.ResearchReportCacheEntity;
import com.agentinvest.research.mapper.ResearchReportCacheMapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
public class ResearchReportCacheService extends ServiceImpl<ResearchReportCacheMapper, ResearchReportCacheEntity> {

    public void upsertOne(ResearchReportCacheEntity entity) {
        if (entity == null) {
            return;
        }
        getBaseMapper().upsert(
                entity.getStockCode(),
                entity.getStockName(),
                entity.getSource(),
                entity.getTitle(),
                entity.getSummary(),
                entity.getUrl(),
                entity.getPublishedAt(),
                entity.getFetchedAt(),
                entity.getContentHash(),
                entity.getRawPayload()
        );
    }

    public int upsertBatch(List<ResearchReportCacheEntity> entities) {
        if (entities == null || entities.isEmpty()) {
            return 0;
        }
        log.info("research_cache_upsert_batch count={}", entities.size());
        return getBaseMapper().upsertBatch(entities);
    }

    public List<ResearchReportCacheEntity> listRecentByStockCode(String stockCode, Integer limit) {
        int safeLimit = limit == null || limit <= 0 ? 20 : Math.min(limit, 200);
        return getBaseMapper().listRecentByStockCode(stockCode, safeLimit);
    }
}
