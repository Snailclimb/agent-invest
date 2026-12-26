package com.agentinvest.controller;

import com.agentinvest.agent.core.port.LlmUsageQueryPort;
import com.agentinvest.common.result.Result;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.llm.LlmProviderConfigService;
import com.agentinvest.llm.form.LlmProviderConfigForm;
import com.agentinvest.llm.form.TestConnectionForm;
import com.agentinvest.llm.vo.LlmProviderConfigVO;
import com.agentinvest.llm.vo.LlmUsageQualityVO;
import com.agentinvest.llm.vo.TestConnectionResultVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 模型配置控制器
 */
@RestController
@RequiredArgsConstructor
public class ModelConfigController {

    private final LlmProviderConfigService llmProviderConfigService;
    private final LlmUsageQueryPort llmUsageQueryPort;

    @GetMapping("/api/model-config/providers")
    public Result<List<LlmProviderConfigVO>> listProviders() {
        StpUtils.requireAdmin();
        return Result.success(llmProviderConfigService.listConfigs());
    }

    @GetMapping("/api/model-config/usage-quality")
    public Result<List<LlmUsageQualityVO>> getUsageQuality(
            @RequestParam(value = "days", defaultValue = "7") int days) {
        StpUtils.requireAdmin();
        int safeDays = Math.max(1, Math.min(days, 90));
        LocalDateTime startTime = LocalDateTime.now().minusDays(safeDays);
        List<LlmUsageQualityVO> summaries = llmUsageQueryPort.getQualitySummaries(startTime, null)
                .stream()
                .map(LlmUsageQualityVO::from)
                .toList();
        return Result.success(summaries);
    }

    @PutMapping("/api/model-config/providers/{providerId}")
    public Result<Void> saveProvider(
            @PathVariable("providerId") String providerId,
            @Valid @RequestBody LlmProviderConfigForm form
    ) {
        StpUtils.requireAdmin();
        llmProviderConfigService.upsertConfig(providerId, form);
        return Result.success();
    }

    @DeleteMapping("/api/model-config/providers/{providerId}")
    public Result<Void> deleteProvider(@PathVariable("providerId") String providerId) {
        StpUtils.requireAdmin();
        llmProviderConfigService.deleteConfig(providerId);
        return Result.success();
    }

    @PostMapping("/api/model-config/providers/test-connection")
    public Result<TestConnectionResultVO> testConnection(
            @Valid @RequestBody TestConnectionForm form
    ) {
        StpUtils.requireAdmin();
        TestConnectionResultVO result = llmProviderConfigService.testConnection(form);
        return Result.success(result);
    }

    @PostMapping("/api/model-config/providers/{providerId}/test")
    public Result<TestConnectionResultVO> testProviderById(
            @PathVariable("providerId") String providerId
    ) {
        StpUtils.requireAdmin();
        TestConnectionResultVO result = llmProviderConfigService.testConnectionByProviderId(providerId);
        return Result.success(result);
    }
}
