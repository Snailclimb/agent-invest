package com.agentinvest.controller;

import com.agentinvest.agent.application.prompt.PromptTemplateService;
import com.agentinvest.agent.core.model.PromptTemplate;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.Result;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.InputValidator;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.form.prompt.ActivateVersionForm;
import com.agentinvest.form.prompt.CreateVersionForm;
import com.agentinvest.vo.prompt.PromptTemplateVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 提示词模板管理
 */
@RestController
@RequestMapping("/api/prompt-template")
@RequiredArgsConstructor
public class PromptTemplateController {

    private final PromptTemplateService promptTemplateService;

    @GetMapping("/list")
    public Result<List<PromptTemplateVO>> list(@RequestParam(required = false) String agentRole) {
        return Result.success(promptTemplateService.listTemplates(agentRole).stream().map(this::toPromptTemplateVO).toList());
    }

    @GetMapping("/active")
    public Result<PromptTemplateVO> active(@RequestParam String agentRole) {
        PromptTemplate template = promptTemplateService.getActiveTemplate(agentRole);
        if (template == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "未找到生效中的提示词模板");
        }
        return Result.success(toPromptTemplateVO(template));
    }

    @PostMapping("/version")
    public Result<PromptTemplateVO> createVersion(@Valid @RequestBody CreateVersionForm form) {
        StpUtils.requireAdmin();
        PromptTemplate template = promptTemplateService.createNewVersion(
                form.getAgentRole(),
                form.getName(),
                form.getContent(),
                form.getDescription(),
                form.getActivateNow()
        );
        return Result.success(toPromptTemplateVO(template));
    }

    @PostMapping("/activate")
    public Result<Void> activate(@Valid @RequestBody ActivateVersionForm form) {
        StpUtils.requireAdmin();
        promptTemplateService.activateVersion(form.getAgentRole(), form.getVersion());
        return Result.success();
    }

    @DeleteMapping("/{agentRole}/{version}")
    public Result<Void> deleteTemplate(@PathVariable String agentRole, @PathVariable int version) {
        StpUtils.requireAdmin();
        InputValidator.requireNonBlank(agentRole, "agentRole");
        promptTemplateService.deleteTemplate(agentRole.trim(), version);
        return Result.success();
    }

    @PutMapping("/{agentRole}/{version}/rename")
    public Result<Void> renameTemplate(@PathVariable String agentRole, @PathVariable int version,
                                       @RequestBody Map<String, String> body) {
        StpUtils.requireAdmin();
        InputValidator.requireNonBlank(agentRole, "agentRole");
        String name = InputValidator.validateName(body.get("name"));
        promptTemplateService.renameTemplate(agentRole.trim(), version, name);
        return Result.success();
    }

    private PromptTemplateVO toPromptTemplateVO(PromptTemplate template) {
        PromptTemplate source = Objects.requireNonNull(template, "prompt template must not be null");
        return PromptTemplateVO.builder()
                .id(source.id())
                .agentRole(source.agentRole())
                .version(source.version())
                .name(source.name())
                .content(source.content())
                .variables(source.variables())
                .isActive(source.active())
                .description(source.description())
                .createdAt(source.createdAt())
                .build();
    }
}
