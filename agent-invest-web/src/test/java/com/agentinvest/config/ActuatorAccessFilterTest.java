package com.agentinvest.config;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.StpUtils;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ActuatorAccessFilterTest {
    @Test void healthIsPublicButDiagnosticPathsRequireCurrentAdmin() throws Exception {
        var filter = new ActuatorAccessFilter();
        var health = new MockHttpServletRequest(); health.setServletPath("/actuator/health/readiness");
        var metrics = new MockHttpServletRequest(); metrics.setServletPath("/actuator/metrics");
        assertThat(filter.shouldNotFilter(health)).isTrue();
        assertThat(filter.shouldNotFilter(metrics)).isFalse();
        var response = new MockHttpServletResponse();
        var chain = mock(jakarta.servlet.FilterChain.class);
        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::requireAdmin).thenThrow(new BusinessException(ResultCode.FORBIDDEN));
            filter.doFilterInternal(metrics, response, chain);
            assertThat(response.getStatus()).isEqualTo(403);
            verifyNoInteractions(chain);
            stp.when(StpUtils::requireAdmin).thenAnswer(call -> null);
            filter.doFilterInternal(metrics, new MockHttpServletResponse(), chain);
            verify(chain).doFilter(eq(metrics), any());
        }
    }
}
