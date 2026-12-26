package com.agentinvest.strategy;

import com.agentinvest.agent.application.debate.DebateConfigResolver;
import com.agentinvest.agent.core.model.debate.DebateConfig;
import com.agentinvest.analysis.entity.AnalysisSessionEntity;
import com.agentinvest.analysis.mapper.AnalysisSessionMapper;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.mcp.McpServerConfigService;
import com.agentinvest.news.NewsSearchService;
import com.agentinvest.strategy.entity.Strategy;
import com.agentinvest.strategy.mapper.StrategyMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 策略服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StrategyService extends ServiceImpl<StrategyMapper, Strategy> implements StrategyDomainService {

    private final AnalysisSessionMapper analysisSessionMapper;
    private final McpServerConfigService mcpServerConfigService;
    private final DebateConfigResolver debateConfigResolver;

    /**
     * 获取用户的策略列表
     */
    @Override
    public List<Strategy> getUserStrategies() {
        Long userId = StpUtils.getUserId();
        return list(new LambdaQueryWrapper<Strategy>()
                .eq(Strategy::getUserId, userId)
                .orderByDesc(Strategy::getIsDefault)
                .orderByDesc(Strategy::getCreatedAt));
    }

    /**
     * 获取用户的默认策略
     */
    @Override
    public Strategy getDefaultStrategy() {
        Long userId = StpUtils.getUserId();
        return getOne(new LambdaQueryWrapper<Strategy>()
                .eq(Strategy::getUserId, userId)
                .eq(Strategy::getIsDefault, true));
    }

    /**
     * 获取当前用户可访问的策略详情
     */
    @Override
    public Strategy getUserStrategyById(Long id) {
        if (id == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "策略ID不能为空");
        }
        Strategy strategy = getById(id);
        if (strategy == null) {
            throw new BusinessException(ResultCode.STRATEGY_NOT_FOUND, "策略不存在");
        }
        Long userId = StpUtils.getUserId();
        if (!userId.equals(strategy.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权限访问此策略");
        }
        return strategy;
    }

    /**
     * 创建策略
     */
    @Transactional(rollbackFor = Exception.class)
    @Override
    public Strategy createStrategy(Strategy strategy) {
        Long userId = StpUtils.getUserId();
        strategy.setUserId(userId);
        validateAndNormalizeAnalysisConfiguration(strategy);
        normalizeSearchProvider(strategy);
        validateMcpBindings(strategy);

        // 如果设为默认，先清除其他默认
        if (Boolean.TRUE.equals(strategy.getIsDefault())) {
            clearDefault(userId);
        }

        boolean saved = save(strategy);
        if (!saved) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "创建策略失败");
        }
        log.info("strategy_created userId={} strategyId={}", userId, strategy.getId());
        return strategy;
    }

    /**
     * 更新策略
     */
    @Transactional(rollbackFor = Exception.class)
    @Override
    public Strategy updateStrategy(Long id, Strategy strategy) {
        Strategy existing = getById(id);
        if (existing == null) {
            throw new BusinessException(ResultCode.STRATEGY_NOT_FOUND, "策略不存在");
        }

        // 检查权限
        if (!existing.getUserId().equals(StpUtils.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权修改此策略");
        }
        validateAndNormalizeAnalysisConfiguration(strategy);
        normalizeSearchProvider(strategy);
        validateMcpBindings(strategy);

        // 如果设为默认，先清除其他默认
        if (Boolean.TRUE.equals(strategy.getIsDefault())) {
            clearDefault(StpUtils.getUserId());
        }

        strategy.setId(id);
        boolean updated = updateById(strategy);
        if (!updated) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "更新策略失败");
        }
        return strategy;
    }

    /**
     * 删除策略
     */
    @Transactional(rollbackFor = Exception.class)
    @Override
    public void deleteStrategy(Long id) {
        Strategy existing = getById(id);
        if (existing == null) {
            throw new BusinessException(ResultCode.STRATEGY_NOT_FOUND, "策略不存在");
        }

        // 检查权限
        if (!existing.getUserId().equals(StpUtils.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权删除此策略");
        }

        // 检查是否有分析会话引用该策略
        long sessionCount = analysisSessionMapper.selectCount(
                new LambdaQueryWrapper<AnalysisSessionEntity>()
                        .eq(AnalysisSessionEntity::getStrategyId, id));
        if (sessionCount > 0) {
            throw new BusinessException(ResultCode.BAD_REQUEST,
                    "该策略已被 " + sessionCount + " 个分析会话引用，无法删除。请改为停用策略。");
        }

        boolean removed = removeById(id);
        if (!removed) {
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "删除策略失败");
        }
    }

    /**
     * 清除默认策略
     */
    private void clearDefault(Long userId) {
        update(new LambdaUpdateWrapper<Strategy>()
                .eq(Strategy::getUserId, userId)
                .eq(Strategy::getIsDefault, true)
                .set(Strategy::getIsDefault, false));
    }

    private void normalizeSearchProvider(Strategy strategy) {
        String provider = strategy.getSearchProvider();
        if (provider == null || provider.isBlank()) {
            strategy.setSearchProvider("BOCHA");
            return;
        }
        provider = provider.trim().toUpperCase(Locale.ROOT);
        if (!NewsSearchService.PROVIDER_SELECTIONS.contains(provider)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的搜索 Provider: " + strategy.getSearchProvider());
        }
        strategy.setSearchProvider(provider);
    }

    private void validateAndNormalizeAnalysisConfiguration(Strategy strategy) {
        String mode = strategy.getAnalysisMode();
        if (mode == null || mode.isBlank()) {
            strategy.setAnalysisMode("PIPELINE");
            return;
        }
        String normalizedMode = mode.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("PIPELINE", "DEBATE").contains(normalizedMode)) {
            throw new BusinessException(
                    ResultCode.BAD_REQUEST, "不支持的分析模式: " + strategy.getAnalysisMode());
        }
        strategy.setAnalysisMode(normalizedMode);
        if ("DEBATE".equals(normalizedMode)) {
            strategy.setDebateConfig(resolveDebateConfig(strategy).toMap());
        }
    }

    @Override
    public DebateConfig resolveDebateConfig(Strategy strategy) {
        try {
            return debateConfigResolver.resolve(strategy != null ? strategy.getDebateConfig() : null);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ResultCode.BAD_REQUEST, ex.getMessage());
        }
    }

    private void validateMcpBindings(Strategy strategy) {
        StrategyMcpBindings bindings = StrategyMcpBindings.from(strategy);
        Set<Long> ids = new LinkedHashSet<>(bindings.serverIds());
        bindings.roleServerIds().values().forEach(ids::addAll);
        mcpServerConfigService.requireCurrentUserOwnsAll(ids);
    }

    @Override
    public Strategy getById(Long id) {
        return super.getById(id);
    }
}
