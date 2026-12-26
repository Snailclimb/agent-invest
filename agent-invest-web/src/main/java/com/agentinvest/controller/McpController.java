package com.agentinvest.controller;

import com.agentinvest.common.result.Result;
import com.agentinvest.form.mcp.McpServerSaveForm;
import com.agentinvest.form.mcp.McpToolPermissionForm;
import com.agentinvest.mcp.McpServerConfigService;
import com.agentinvest.mcp.client.McpAgentToolAdapter;
import com.agentinvest.mcp.client.McpClientManager;
import com.agentinvest.mcp.entity.McpServerConfigEntity;
import com.agentinvest.vo.mcp.McpServerVO;
import com.agentinvest.vo.mcp.McpToolVO;
import com.agentinvest.common.util.StpUtils;
import io.modelcontextprotocol.spec.McpSchema;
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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 服务管理 API。
 *
 * GET    /api/mcp/servers              列表
 * POST   /api/mcp/servers              新增
 * PUT    /api/mcp/servers/{id}         更新
 * DELETE /api/mcp/servers/{id}         删除
 * POST   /api/mcp/servers/{id}/test    测试连接
 * GET    /api/mcp/servers/{id}/tools   查看工具列表
 */
@RestController
@RequestMapping("/api/mcp")
@RequiredArgsConstructor
public class McpController {

    private final McpServerConfigService service;
    private final McpClientManager clientManager;

    @GetMapping("/servers")
    public Result<List<McpServerVO>> list() {
        StpUtils.requireLogin();
        return Result.success(service.listForCurrentUser().stream().map(this::toVO).toList());
    }

    @GetMapping("/servers/{id}")
    public Result<McpServerVO> getById(@PathVariable Long id) {
        StpUtils.requireLogin();
        return Result.success(toVO(service.getOwned(id)));
    }

    @PostMapping("/servers")
    public Result<McpServerVO> create(@Valid @RequestBody McpServerSaveForm form) {
        StpUtils.requireLogin();
        McpServerConfigEntity created = service.create(toEntity(form));
        return Result.success(toVO(created));
    }

    @PutMapping("/servers/{id}")
    public Result<McpServerVO> update(@PathVariable Long id, @Valid @RequestBody McpServerSaveForm form) {
        StpUtils.requireLogin();
        service.getOwned(id);
        McpServerConfigEntity updated = service.update(id, toEntity(form));
        clientManager.invalidate(id);
        return Result.success(toVO(updated));
    }

    @DeleteMapping("/servers/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        StpUtils.requireLogin();
        service.getOwned(id);
        service.delete(id);
        clientManager.invalidate(id);
        return Result.success();
    }

    @PutMapping("/servers/{id}/tool-permission")
    public Result<McpServerVO> setToolPermission(
            @PathVariable Long id,
            @Valid @RequestBody McpToolPermissionForm form) {
        StpUtils.requireLogin();
        McpServerConfigEntity updated = service.setToolPermission(
                id, form.getToolName(), form.isAllowed());
        return Result.success(toVO(updated));
    }

    @PostMapping("/servers/{id}/test")
    public Result<Map<String, Object>> test(@PathVariable Long id) {
        StpUtils.requireLogin();
        McpServerConfigEntity entity = service.getOwned(id);
        McpClientManager.TestResult tr = clientManager.testConnection(entity);
        service.recordTestResult(id, tr.success(), tr.message());
        Map<String, Object> data = new HashMap<>();
        data.put("success", tr.success());
        data.put("message", tr.message());
        data.put("toolCount", tr.toolCount());
        return Result.success(data);
    }

    @GetMapping("/servers/{id}/tools")
    public Result<List<McpToolVO>> tools(@PathVariable Long id) {
        StpUtils.requireLogin();
        McpServerConfigEntity entity = service.getOwned(id);
        List<McpSchema.Tool> tools = clientManager.listTools(entity);
        List<McpToolVO> vos = tools.stream().map(t -> McpToolVO.builder()
                .name(t.name())
                .description(t.description())
                .inputSchema(t.inputSchema() == null ? null
                        : Map.of(
                            "type", t.inputSchema().type() == null ? "object" : t.inputSchema().type(),
                            "properties", t.inputSchema().properties() == null ? Map.of() : t.inputSchema().properties(),
                            "required", t.inputSchema().required() == null ? List.of() : t.inputSchema().required()))
                .exposedName(McpAgentToolAdapter.buildExposedName(entity.getId(), t.name()))
                .remoteReadOnlyHint(t.annotations() != null && Boolean.TRUE.equals(t.annotations().readOnlyHint()))
                .allowed(entity.getAllowedTools() != null && entity.getAllowedTools().contains(t.name()))
                .build()).toList();
        return Result.success(vos);
    }

    private McpServerConfigEntity toEntity(McpServerSaveForm form) {
        McpServerConfigEntity e = new McpServerConfigEntity();
        e.setName(form.getName());
        e.setDescription(form.getDescription());
        e.setTransport(form.getTransport());
        e.setEndpoint(form.getEndpoint());
        e.setCommand(form.getCommand());
        e.setArgs(form.getArgs());
        e.setEnv(form.getEnv());
        e.setHeaders(form.getHeaders());
        e.setRequestTimeoutMs(form.getRequestTimeoutMs());
        e.setEnabled(form.getEnabled());
        return e;
    }

    private McpServerVO toVO(McpServerConfigEntity e) {
        return McpServerVO.builder()
                .id(e.getId())
                .name(e.getName())
                .description(e.getDescription())
                .transport(e.getTransport())
                .endpoint(maskEndpoint(e.getEndpoint()))
                .command(e.getCommand())
                .args(e.getArgs())
                .env(maskValues(e.getEnv()))
                .headers(maskValues(e.getHeaders()))
                .allowedTools(e.getAllowedTools() == null ? List.of() : e.getAllowedTools())
                .requestTimeoutMs(e.getRequestTimeoutMs())
                .enabled(e.getEnabled())
                .lastTestStatus(e.getLastTestStatus())
                .lastTestMessage(e.getLastTestMessage())
                .lastTestAt(e.getLastTestAt())
                .createdAt(e.getCreatedAt())
                .updatedAt(e.getUpdatedAt())
                .build();
    }

    /** env / headers 的值一律按凭据处理，不能根据键名猜测是否敏感。 */
    private Map<String, String> maskValues(Map<String, String> src) {
        if (src == null || src.isEmpty()) return src;
        Map<String, String> out = new HashMap<>();
        for (Map.Entry<String, String> e : src.entrySet()) {
            String v = e.getValue();
            if (v == null) {
                out.put(e.getKey(), null);
            } else {
                out.put(e.getKey(), maskSecret(v));
            }
        }
        return out;
    }

    /** endpoint 的任意 query value 都可能承载租户标识或临时凭据。 */
    private String maskEndpoint(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) return endpoint;
        int q = endpoint.indexOf('?');
        if (q < 0) return endpoint;
        String base = endpoint.substring(0, q + 1);
        String[] params = endpoint.substring(q + 1).split("&");
        StringBuilder sb = new StringBuilder(base);
        for (int i = 0; i < params.length; i++) {
            if (i > 0) sb.append('&');
            int eq = params[i].indexOf('=');
            if (eq < 0) {
                sb.append(params[i]);
                continue;
            }
            String key = params[i].substring(0, eq);
            String value = params[i].substring(eq + 1);
            sb.append(key).append('=').append(maskSecret(value));
        }
        return sb.toString();
    }

    private String maskSecret(String value) {
        if (value == null || value.isBlank()) return value;
        if (value.length() <= 4) return "***";
        return value.substring(0, 2) + "***" + value.substring(value.length() - 2);
    }
}
