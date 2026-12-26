package com.agentinvest.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.form.mcp.McpServerSaveForm;
import com.agentinvest.mcp.McpServerConfigService;
import com.agentinvest.mcp.client.McpClientManager;
import com.agentinvest.mcp.entity.McpServerConfigEntity;
import com.agentinvest.vo.mcp.McpServerVO;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class McpControllerMaskingTest {

    @Test
    void responseNeverReturnsPlaintextMcpEnvironmentHeaderOrQueryValues() {
        McpController controller = new McpController(
                mock(McpServerConfigService.class), mock(McpClientManager.class));
        McpServerConfigEntity entity = new McpServerConfigEntity();
        entity.setEndpoint("https://mcp.example.com/api?tenant=secret-tenant&api_key=secret-key");
        entity.setEnv(Map.of("REGION", "cn-north-1", "API_KEY", "secret-key"));
        entity.setHeaders(Map.of("X-Tenant", "secret-tenant"));

        McpServerVO vo = ReflectionTestUtils.invokeMethod(controller, "toVO", entity);

        assertThat(vo).isNotNull();
        assertThat(vo.getEndpoint()).doesNotContain("secret-tenant", "secret-key");
        assertThat(vo.getEnv().values()).allMatch(value -> value.contains("***"));
        assertThat(vo.getHeaders().values()).allMatch(value -> value.contains("***"));
    }

    @Test
    void updateDoesNotInvalidateAnotherUsersClientBeforeOwnershipCheck() {
        McpServerConfigService service = mock(McpServerConfigService.class);
        McpClientManager clientManager = mock(McpClientManager.class);
        McpController controller = new McpController(service, clientManager);
        when(service.getOwned(9L)).thenThrow(
                new BusinessException(ResultCode.FORBIDDEN, "无权限"));

        try (var stp = mockStatic(StpUtils.class)) {
            assertThatThrownBy(() -> controller.update(9L, new McpServerSaveForm()))
                    .isInstanceOf(BusinessException.class);
        }

        verify(clientManager, never()).invalidate(9L);
        verify(service, never()).update(org.mockito.ArgumentMatchers.eq(9L),
                org.mockito.ArgumentMatchers.any());
    }
}
