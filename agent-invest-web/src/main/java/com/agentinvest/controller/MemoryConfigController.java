package com.agentinvest.controller;

import com.agentinvest.agent.application.MemoryConfigService;
import com.agentinvest.agent.core.model.MemoryConfig;
import com.agentinvest.common.result.Result;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.form.memory.MemoryConfigForm;
import com.agentinvest.vo.memory.MemoryConfigVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 记忆配置控制器
 */
@RestController
@RequestMapping("/api/memory-config")
@RequiredArgsConstructor
public class MemoryConfigController {

    private final MemoryConfigService memoryConfigService;

    @GetMapping
    public Result<MemoryConfigVO> getConfig() {
        Long userId = StpUtils.getUserId();
        return Result.success(toVO(memoryConfigService.getConfig(userId)));
    }

    @PutMapping
    public Result<MemoryConfigVO> saveConfig(
            @RequestBody MemoryConfigForm form
    ) {
        Long userId = StpUtils.getUserId();
        MemoryConfig saved = memoryConfigService.saveConfig(userId, toConfig(form));
        return Result.success(toVO(saved));
    }

    private MemoryConfig toConfig(MemoryConfigForm form) {
        if (form == null) {
            return null;
        }
        return new MemoryConfig(
                form.getEnabled(),
                form.getSummaryModel(),
                form.getRecentRoundsKeep(),
                form.getCompressionThreshold(),
                form.getMaxKeyFacts(),
                form.getSummaryMaxLength()
        );
    }

    private MemoryConfigVO toVO(MemoryConfig config) {
        return MemoryConfigVO.builder()
                .enabled(config.getEnabled())
                .summaryModel(config.getSummaryModel())
                .recentRoundsKeep(config.getRecentRoundsKeep())
                .compressionThreshold(config.getCompressionThreshold())
                .maxKeyFacts(config.getMaxKeyFacts())
                .summaryMaxLength(config.getSummaryMaxLength())
                .build();
    }
}
