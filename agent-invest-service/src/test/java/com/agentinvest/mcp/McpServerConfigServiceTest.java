package com.agentinvest.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.agentinvest.common.util.StpUtils;
import com.agentinvest.common.util.SensitiveDataEncryptor;
import com.agentinvest.mcp.entity.McpServerConfigEntity;
import com.agentinvest.mcp.mapper.McpServerConfigMapper;
import com.baomidou.mybatisplus.core.conditions.SharedString;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class McpServerConfigServiceTest {

    @Test
    void secretFieldsAreEncryptedAtRestAndCanBeDecryptedForServerSideUse() {
        SensitiveDataEncryptor encryptor = new SensitiveDataEncryptor();
        ReflectionTestUtils.setField(encryptor, "masterKey", "mcp-test-key-with-sufficient-entropy");
        McpServerConfigService service = new McpServerConfigService(encryptor);

        Map<String, String> encrypted = service.encryptSecretMap(Map.of(
                "Authorization", "Bearer secret-token",
                "API_KEY", "secret-key"));

        assertThat(encrypted.values()).allMatch(encryptor::isEncrypted);
        assertThat(service.decryptSecretMap(encrypted)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "Authorization", "Bearer secret-token",
                "API_KEY", "secret-key"));

        McpServerConfigEntity entity = new McpServerConfigEntity();
        entity.setEndpoint("https://mcp.example.com/api?api_key=secret-key");
        service.encryptSecretFields(entity);
        assertThat(entity.getEndpoint()).startsWith("ENC:");
        assertThat(service.decryptForUse(entity).getEndpoint())
                .isEqualTo("https://mcp.example.com/api?api_key=secret-key");

        assertThat(service.mergeMaskedEndpoint(
                        "https://mcp.example.com/api?tenant=secret-tenant",
                        "https://mcp.example.com/api?tenant=se***nt"))
                .isEqualTo("https://mcp.example.com/api?tenant=secret-tenant");
    }

    @Test
    void updatesOneToolPermissionAtomicallyForTheCurrentOwner() {
        McpServerConfigMapper mapper = mock(McpServerConfigMapper.class);
        McpServerConfigService service = new McpServerConfigService(mock(SensitiveDataEncryptor.class));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        McpServerConfigEntity entity = new McpServerConfigEntity();
        entity.setId(7L);
        entity.setUserId(42L);
        when(mapper.selectById(7L)).thenReturn(entity);
        when(mapper.updateToolPermission(7L, 42L, "search_news", false)).thenReturn(1);

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            service.setToolPermission(7L, "search_news", false);
        }

        verify(mapper).updateToolPermission(7L, 42L, "search_news", false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void generalUpdateLocksTheRowBeforeWritingThePermissionBearingEntity() {
        SensitiveDataEncryptor encryptor = new SensitiveDataEncryptor();
        ReflectionTestUtils.setField(encryptor, "masterKey", "mcp-test-key-with-sufficient-entropy");
        McpServerConfigMapper mapper = mock(McpServerConfigMapper.class);
        McpServerConfigService service = new McpServerConfigService(encryptor);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        McpServerConfigEntity existing = new McpServerConfigEntity();
        existing.setId(7L);
        existing.setUserId(42L);
        existing.setName("server");
        existing.setTransport("STREAMABLE_HTTP");
        existing.setEndpoint("https://mcp.example.com/api");
        existing.setAllowedTools(java.util.List.of("search_news"));
        when(mapper.selectOne(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(true)))
                .thenReturn(existing);
        when(mapper.selectCount(org.mockito.ArgumentMatchers.any())).thenReturn(0L);
        when(mapper.updateById(org.mockito.ArgumentMatchers.any(McpServerConfigEntity.class))).thenReturn(1);
        McpServerConfigEntity input = new McpServerConfigEntity();
        input.setName("server");
        input.setTransport("STREAMABLE_HTTP");
        input.setEndpoint("https://mcp.example.com/api");

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            service.update(7L, input);
        }

        ArgumentCaptor<LambdaQueryWrapper<McpServerConfigEntity>> query =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectOne(query.capture(), org.mockito.ArgumentMatchers.eq(true));
        SharedString lastSql = (SharedString) ReflectionTestUtils.getField(query.getValue(), "lastSql");
        assertThat(lastSql).isNotNull();
        assertThat(lastSql.getStringValue()).contains("FOR UPDATE");
    }

    @Test
    void recordingATestResultUpdatesOnlyTestColumns() {
        McpServerConfigMapper mapper = mock(McpServerConfigMapper.class);
        McpServerConfigService service = new McpServerConfigService(mock(SensitiveDataEncryptor.class));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        McpServerConfigEntity stored = new McpServerConfigEntity();
        stored.setId(7L);
        stored.setAllowedTools(java.util.List.of("search_news"));
        when(mapper.selectById(7L)).thenReturn(stored);
        when(mapper.updateById(org.mockito.ArgumentMatchers.any(McpServerConfigEntity.class))).thenReturn(1);

        service.recordTestResult(7L, true, "connected");

        ArgumentCaptor<McpServerConfigEntity> patch = ArgumentCaptor.forClass(McpServerConfigEntity.class);
        verify(mapper).updateById(patch.capture());
        assertThat(patch.getValue().getId()).isEqualTo(7L);
        assertThat(patch.getValue().getLastTestStatus()).isEqualTo("OK");
        assertThat(patch.getValue().getLastTestMessage()).isEqualTo("connected");
        assertThat(patch.getValue().getLastTestAt()).isNotNull();
        assertThat(patch.getValue().getAllowedTools()).isNull();
        assertThat(patch.getValue().getName()).isNull();
    }

    @Test
    void legacySecretMigrationUpdatesOnlyCredentialColumns() {
        SensitiveDataEncryptor encryptor = new SensitiveDataEncryptor();
        ReflectionTestUtils.setField(encryptor, "masterKey", "mcp-test-key-with-sufficient-entropy");
        McpServerConfigMapper mapper = mock(McpServerConfigMapper.class);
        McpServerConfigService service = new McpServerConfigService(encryptor);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        McpServerConfigEntity stored = new McpServerConfigEntity();
        stored.setId(7L);
        stored.setName("server");
        stored.setEndpoint("https://mcp.example.com?token=plain");
        stored.setHeaders(Map.of("Authorization", "Bearer plain"));
        stored.setAllowedTools(java.util.List.of("search_news"));
        when(mapper.selectList(org.mockito.ArgumentMatchers.any(
                        com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(java.util.List.of(stored));
        when(mapper.updateById(org.mockito.ArgumentMatchers.any(McpServerConfigEntity.class))).thenReturn(1);

        service.migrateLegacyPlaintextSecrets();

        ArgumentCaptor<McpServerConfigEntity> patch = ArgumentCaptor.forClass(McpServerConfigEntity.class);
        verify(mapper).updateById(patch.capture());
        assertThat(patch.getValue().getId()).isEqualTo(7L);
        assertThat(patch.getValue().getEndpoint()).startsWith("ENC:");
        assertThat(patch.getValue().getHeaders().get("Authorization")).startsWith("ENC:");
        assertThat(patch.getValue().getAllowedTools()).isNull();
        assertThat(patch.getValue().getName()).isNull();
    }
}
