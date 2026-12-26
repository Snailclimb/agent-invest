package com.agentinvest.controller;

import com.agentinvest.agent.core.port.LlmProviderPort;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.Result;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.form.strategy.StrategySaveForm;
import com.agentinvest.strategy.StrategyDomainService;
import com.agentinvest.strategy.entity.Strategy;
import com.agentinvest.vo.strategy.StrategyVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

/**
 * 策略控制器
 */
@RestController
@RequestMapping("/api/strategy")
@RequiredArgsConstructor
public class StrategyController {

    private final StrategyDomainService strategyService;
    private final LlmProviderPort llmProviderPort;

    @GetMapping("/debate-providers")
    public Result<List<LlmProviderPort.ProviderOption>> listDebateProviders() {
        return Result.success(llmProviderPort.availableProviderOptions());
    }

    /**
     * 获取用户策略列表
     */
    @GetMapping("/list")
    public Result<List<StrategyVO>> list() {
        List<Strategy> strategies = strategyService.getUserStrategies();
        return Result.success(strategies.stream().map(this::toStrategyVO).toList());
    }

    /**
     * 获取默认策略
     */
    @GetMapping("/default")
    public Result<StrategyVO> getDefault() {
        Strategy strategy = strategyService.getDefaultStrategy();
        if (strategy == null) {
            throw new BusinessException(ResultCode.STRATEGY_NOT_FOUND, "默认策略不存在");
        }
        return Result.success(toStrategyVO(strategy));
    }

    /**
     * 获取策略详情
     */
    @GetMapping("/{id}")
    public Result<StrategyVO> getById(@PathVariable Long id) {
        Strategy strategy = strategyService.getUserStrategyById(id);
        return Result.success(toStrategyVO(strategy));
    }

    /**
     * 创建策略
     */
    @PostMapping
    public Result<StrategyVO> create(@Valid @RequestBody StrategySaveForm form) {
        Strategy created = strategyService.createStrategy(toStrategyEntity(form));
        return Result.success(toStrategyVO(created));
    }

    /**
     * 更新策略
     */
    @PutMapping("/{id}")
    public Result<StrategyVO> update(@PathVariable Long id, @Valid @RequestBody StrategySaveForm form) {
        Strategy updated = strategyService.updateStrategy(id, toStrategyEntity(form));
        return Result.success(toStrategyVO(updated));
    }

    /**
     * 删除策略
     */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        strategyService.deleteStrategy(id);
        return Result.success();
    }

    private Strategy toStrategyEntity(StrategySaveForm form) {
        Strategy strategy = new Strategy();
        strategy.setName(form.getName());
        strategy.setDescription(form.getDescription());
        strategy.setAnalysisMode(form.getAnalysisMode());
        strategy.setDefaultLlmConfig(form.getDefaultLlmConfig());
        strategy.setDebateConfig(form.getDebateConfig());
        strategy.setMcpServers(form.getMcpServers());
        strategy.setRoleMcpServers(form.getRoleMcpServers());
        strategy.setSearchProvider(form.getSearchProvider());
        strategy.setIsDefault(form.getIsDefault());
        strategy.setIsActive(form.getIsActive());
        return strategy;
    }

    private StrategyVO toStrategyVO(Strategy strategy) {
        Strategy source = Objects.requireNonNull(strategy, "strategy must not be null");
        return StrategyVO.builder()
                .id(source.getId())
                .name(source.getName())
                .description(source.getDescription())
                .analysisMode(source.getAnalysisMode())
                .defaultLlmConfig(source.getDefaultLlmConfig())
                .debateConfig(source.getDebateConfig())
                .mcpServers(source.getMcpServers())
                .roleMcpServers(source.getRoleMcpServers())
                .searchProvider(source.getSearchProvider())
                .isDefault(source.getIsDefault())
                .isActive(source.getIsActive())
                .createdAt(source.getCreatedAt())
                .updatedAt(source.getUpdatedAt())
                .build();
    }
}
