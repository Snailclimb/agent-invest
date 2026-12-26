package com.agentinvest.mcp;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.SensitiveDataEncryptor;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.mcp.entity.McpServerConfigEntity;
import com.agentinvest.mcp.mapper.McpServerConfigMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

/**
 * MCP 服务配置 CRUD。
 *
 * 设计要点：
 * - STDIO 传输默认禁用（受 mcp.allow-stdio 配置控制），只有显式开启才允许保存。
 * - 同一用户下 name 唯一。
 */
@Slf4j
@Service
public class McpServerConfigService extends ServiceImpl<McpServerConfigMapper, McpServerConfigEntity> {

    public static final String TRANSPORT_STREAMABLE_HTTP = "STREAMABLE_HTTP";
    public static final String TRANSPORT_SSE = "SSE";
    public static final String TRANSPORT_STDIO = "STDIO";

    private final SensitiveDataEncryptor encryptor;

    public McpServerConfigService(SensitiveDataEncryptor encryptor) {
        this.encryptor = encryptor;
    }

    @Value("${agentinvest.mcp.allow-stdio:false}")
    private boolean allowStdio;

    public List<McpServerConfigEntity> listForCurrentUser() {
        Long userId = StpUtils.getUserId();
        return decryptForUse(list(new LambdaQueryWrapper<McpServerConfigEntity>()
                .eq(McpServerConfigEntity::getUserId, userId)
                .orderByDesc(McpServerConfigEntity::getCreatedAt)));
    }

    public McpServerConfigEntity getOwned(Long id) {
        if (id == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "id 不能为空");
        }
        McpServerConfigEntity entity = getById(id);
        if (entity == null) {
            throw new BusinessException(ResultCode.MCP_SERVER_NOT_FOUND);
        }
        Long userId = StpUtils.getUserId();
        if (!userId.equals(entity.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权访问该 MCP 服务");
        }
        return decryptForUse(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public McpServerConfigEntity create(McpServerConfigEntity input) {
        Long userId = StpUtils.getUserId();
        normalize(input);
        ensureTransportAllowed(input);
        ensureNameUnique(userId, input.getName(), null);
        input.setUserId(userId);
        if (input.getEnabled() == null) {
            input.setEnabled(Boolean.TRUE);
        }
        if (input.getRequestTimeoutMs() == null) {
            input.setRequestTimeoutMs(30000);
        }
        encryptSecretFields(input);
        save(input);
        log.info("mcp_server_created userId={} id={} transport={}", userId, input.getId(), input.getTransport());
        return decryptForUse(input);
    }

    @Transactional(rollbackFor = Exception.class)
    public McpServerConfigEntity update(Long id, McpServerConfigEntity input) {
        McpServerConfigEntity existing = getOwnedForUpdate(id);
        normalize(input);
        ensureTransportAllowed(input);
        ensureNameUnique(existing.getUserId(), input.getName(), id);

        existing.setName(input.getName());
        existing.setDescription(input.getDescription());
        existing.setTransport(input.getTransport());
        existing.setEndpoint(mergeMaskedEndpoint(existing.getEndpoint(), input.getEndpoint()));
        existing.setCommand(input.getCommand());
        existing.setArgs(input.getArgs());
        existing.setEnv(mergeSecretMap(existing.getEnv(), input.getEnv()));
        existing.setHeaders(mergeSecretMap(existing.getHeaders(), input.getHeaders()));
        if (input.getRequestTimeoutMs() != null) {
            existing.setRequestTimeoutMs(input.getRequestTimeoutMs());
        }
        if (input.getEnabled() != null) {
            existing.setEnabled(input.getEnabled());
        }
        encryptSecretFields(existing);
        updateById(existing);
        return decryptForUse(existing);
    }

    /**
     * Locks the row before a full configuration update. This serializes it with the atomic
     * allowed_tools update so an older entity snapshot can never restore a revoked permission.
     */
    private McpServerConfigEntity getOwnedForUpdate(Long id) {
        Long userId = StpUtils.getUserId();
        McpServerConfigEntity entity = getOne(new LambdaQueryWrapper<McpServerConfigEntity>()
                .eq(McpServerConfigEntity::getId, id)
                .eq(McpServerConfigEntity::getUserId, userId)
                .last("FOR UPDATE"));
        if (entity == null) {
            throw new BusinessException(ResultCode.FORBIDDEN, "MCP 服务不存在或无权限访问");
        }
        return decryptForUse(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        McpServerConfigEntity existing = getOwned(id);
        removeById(existing.getId());
    }

    /** Atomically updates one tool permission so concurrent decisions cannot overwrite each other. */
    @Transactional(rollbackFor = Exception.class)
    public McpServerConfigEntity setToolPermission(Long id, String toolName, boolean allowed) {
        McpServerConfigEntity existing = getOwned(id);
        String safeToolName = requireToolName(toolName);
        int updated = getBaseMapper().updateToolPermission(
                existing.getId(), existing.getUserId(), safeToolName, allowed);
        if (updated != 1) {
            throw new BusinessException(ResultCode.FORBIDDEN, "MCP 服务不存在或无权限访问");
        }
        return getOwned(id);
    }

    /** Checked for every call so revocation also affects adapters created by an active session. */
    public boolean isToolAllowed(Long serverId, Long userId, String toolName) {
        if (serverId == null || userId == null || toolName == null || toolName.isBlank()) {
            return false;
        }
        return getBaseMapper().isToolAllowed(serverId, userId, toolName);
    }

    private String requireToolName(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "MCP 工具名不能为空");
        }
        String normalized = toolName.trim();
        if (normalized.length() > 200) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "MCP 工具名过长");
        }
        return normalized;
    }

    @Transactional(rollbackFor = Exception.class)
    public void recordTestResult(Long id, boolean success, String message) {
        if (getById(id) == null) return;
        McpServerConfigEntity patch = new McpServerConfigEntity();
        patch.setId(id);
        patch.setLastTestStatus(success ? "OK" : "FAIL");
        patch.setLastTestMessage(message);
        patch.setLastTestAt(LocalDateTime.now());
        updateById(patch);
    }

    public List<McpServerConfigEntity> findEnabledByIds(Collection<Long> ids) {
        return findEnabledByIdsForUser(ids, null);
    }

    public List<McpServerConfigEntity> findEnabledByIdsForUser(Collection<Long> ids, Long userId) {
        if (ids == null || ids.isEmpty()) {
            return Collections.emptyList();
        }
        LambdaQueryWrapper<McpServerConfigEntity> wrapper = new LambdaQueryWrapper<McpServerConfigEntity>()
                .in(McpServerConfigEntity::getId, ids)
                .eq(McpServerConfigEntity::getEnabled, Boolean.TRUE);
        if (userId != null) {
            wrapper.eq(McpServerConfigEntity::getUserId, userId);
        }
        return decryptForUse(list(wrapper));
    }

    public void requireCurrentUserOwnsAll(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        Long userId = StpUtils.getUserId();
        long count = count(new LambdaQueryWrapper<McpServerConfigEntity>()
                .in(McpServerConfigEntity::getId, ids)
                .eq(McpServerConfigEntity::getUserId, userId));
        if (count != ids.size()) {
            throw new BusinessException(ResultCode.FORBIDDEN, "包含无权访问或不存在的 MCP 服务");
        }
    }

    private void normalize(McpServerConfigEntity input) {
        if (input.getName() == null || input.getName().isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "MCP 服务名称不能为空");
        }
        if (input.getTransport() == null || input.getTransport().isBlank()) {
            input.setTransport(TRANSPORT_STREAMABLE_HTTP);
        }
        input.setTransport(input.getTransport().toUpperCase());
        if (!List.of(TRANSPORT_STREAMABLE_HTTP, TRANSPORT_SSE, TRANSPORT_STDIO).contains(input.getTransport())) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "不支持的 transport: " + input.getTransport());
        }
        input.setAllowedTools(input.getAllowedTools() == null
                ? List.of()
                : input.getAllowedTools().stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isBlank()).distinct().toList());
        if (TRANSPORT_STDIO.equals(input.getTransport())) {
            if (input.getCommand() == null || input.getCommand().isBlank()) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "STDIO 模式必须填写 command");
            }
        } else {
            if (input.getEndpoint() == null || input.getEndpoint().isBlank()) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "HTTP/SSE 模式必须填写 endpoint");
            }
            validateEndpoint(input.getEndpoint());
        }
    }

    private void validateEndpoint(String endpoint) {
        java.net.URI uri;
        try {
            uri = java.net.URI.create(endpoint);
        } catch (Exception e) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "endpoint URL 格式无效");
        }
        String scheme = uri.getScheme();
        if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "endpoint 必须使用 http/https 协议");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "endpoint 缺少主机地址");
        }
        if (isPrivateOrLoopback(host)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "endpoint 不允许指向内网或本机地址");
        }
    }

    private boolean isPrivateOrLoopback(String host) {
        if ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "::1".equals(host)) {
            return true;
        }
        try {
            java.net.InetAddress addr = java.net.InetAddress.getByName(host);
            return addr.isLoopbackAddress() || addr.isSiteLocalAddress()
                    || addr.isLinkLocalAddress() || addr.isAnyLocalAddress();
        } catch (java.net.UnknownHostException e) {
            return false;
        }
    }

    private void ensureTransportAllowed(McpServerConfigEntity input) {
        if (TRANSPORT_STDIO.equals(input.getTransport())) {
            if (!allowStdio) {
                throw new BusinessException(ResultCode.MCP_TRANSPORT_FORBIDDEN,
                        "STDIO MCP 在当前环境被禁用，如需启用请设置 agentinvest.mcp.allow-stdio=true");
            }
            StpUtils.requireAdmin();
        }
    }

    private void ensureNameUnique(Long userId, String name, Long excludeId) {
        LambdaQueryWrapper<McpServerConfigEntity> q = new LambdaQueryWrapper<McpServerConfigEntity>()
                .eq(McpServerConfigEntity::getUserId, userId)
                .eq(McpServerConfigEntity::getName, name);
        if (excludeId != null) {
            q.ne(McpServerConfigEntity::getId, excludeId);
        }
        if (count(q) > 0) {
            throw new BusinessException(ResultCode.MCP_SERVER_NAME_DUPLICATE);
        }
    }

    private Map<String, String> mergeSecretMap(Map<String, String> existing, Map<String, String> incoming) {
        if (incoming == null) {
            return existing;
        }
        Map<String, String> merged = new HashMap<>();
        for (Map.Entry<String, String> entry : incoming.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (isMaskedSecret(value) && existing != null && existing.containsKey(key)) {
                merged.put(key, existing.get(key));
            } else {
                merged.put(key, value);
            }
        }
        return merged;
    }

    String mergeMaskedEndpoint(String existing, String incoming) {
        if (incoming != null && incoming.contains("***")) {
            return existing;
        }
        return incoming;
    }

    private boolean isMaskedSecret(String value) {
        return value != null && value.contains("***");
    }

    void encryptSecretFields(McpServerConfigEntity entity) {
        entity.setEndpoint(encryptor.encrypt(entity.getEndpoint()));
        entity.setEnv(encryptSecretMap(entity.getEnv()));
        entity.setHeaders(encryptSecretMap(entity.getHeaders()));
    }

    Map<String, String> encryptSecretMap(Map<String, String> source) {
        return transformSecretMap(source, encryptor::encrypt);
    }

    Map<String, String> decryptSecretMap(Map<String, String> source) {
        return transformSecretMap(source, encryptor::decrypt);
    }

    private Map<String, String> transformSecretMap(
            Map<String, String> source, java.util.function.UnaryOperator<String> transformer) {
        if (source == null || source.isEmpty()) {
            return source;
        }
        Map<String, String> transformed = new HashMap<>();
        source.forEach((key, value) -> transformed.put(key, transformer.apply(value)));
        return transformed;
    }

    McpServerConfigEntity decryptForUse(McpServerConfigEntity entity) {
        if (entity != null) {
            entity.setEndpoint(encryptor.decrypt(entity.getEndpoint()));
            entity.setEnv(decryptSecretMap(entity.getEnv()));
            entity.setHeaders(decryptSecretMap(entity.getHeaders()));
        }
        return entity;
    }

    private List<McpServerConfigEntity> decryptForUse(List<McpServerConfigEntity> entities) {
        entities.forEach(this::decryptForUse);
        return entities;
    }

    /** Encrypt credentials written by versions that stored MCP maps as plaintext JSON. */
    @EventListener(ApplicationReadyEvent.class)
    public void migrateLegacyPlaintextSecrets() {
        int migrated = 0;
        for (McpServerConfigEntity entity : list()) {
            if (isPlaintext(entity.getEndpoint())
                    || containsPlaintext(entity.getEnv())
                    || containsPlaintext(entity.getHeaders())) {
                encryptSecretFields(entity);
                McpServerConfigEntity patch = new McpServerConfigEntity();
                patch.setId(entity.getId());
                patch.setEndpoint(entity.getEndpoint());
                patch.setEnv(entity.getEnv());
                patch.setHeaders(entity.getHeaders());
                updateById(patch);
                migrated++;
            }
        }
        if (migrated > 0) {
            log.info("mcp_credentials_migrated count={}", migrated);
        }
    }

    private boolean containsPlaintext(Map<String, String> values) {
        return values != null && values.values().stream()
                .anyMatch(value -> value != null && !value.isBlank() && !encryptor.isEncrypted(value));
    }

    private boolean isPlaintext(String value) {
        return value != null && !value.isBlank() && !encryptor.isEncrypted(value);
    }
}
