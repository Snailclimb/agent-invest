package com.agentinvest.controller;

import com.agentinvest.common.result.Result;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.news.NewsSearchConfigService;
import com.agentinvest.news.form.NewsSearchConfigForm;
import com.agentinvest.news.vo.NewsSearchConfigVO;
import com.agentinvest.news.vo.NewsSearchTestResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/search-config")
public class NewsSearchConfigController {

    private final NewsSearchConfigService newsSearchConfigService;

    @GetMapping
    public Result<NewsSearchConfigVO> getConfig() {
        StpUtils.requireAdmin();
        return Result.success(newsSearchConfigService.getConfig());
    }

    @PutMapping
    public Result<NewsSearchConfigVO> saveConfig(@RequestBody NewsSearchConfigForm form) {
        StpUtils.requireAdmin();
        return Result.success(newsSearchConfigService.saveConfig(form));
    }

    @PostMapping("/providers/{providerId}/test")
    public Result<NewsSearchTestResultVO> testProvider(@PathVariable("providerId") String providerId) {
        StpUtils.requireAdmin();
        return Result.success(newsSearchConfigService.testProvider(providerId));
    }
}
