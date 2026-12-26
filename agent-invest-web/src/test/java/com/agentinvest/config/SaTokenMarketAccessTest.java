package com.agentinvest.config;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.stp.StpUtil;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.exception.GlobalExceptionHandler;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.market.access.MarketReadAdmissionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SaTokenMarketAccessTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private MarketReadAdmissionService admission;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class, SaTokenConfig.class, GlobalExceptionHandler.class);
        context.refresh();
        admission = context.getBean(MarketReadAdmissionService.class);
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @AfterEach
    void close() { context.close(); }

    @Test
    void anonymousMarketRequestIsRejectedBeforeQuotaOrController() throws Exception {
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::checkLogin).thenThrow(NotLoginException.newInstance("login", NotLoginException.NOT_TOKEN, null, null));
            mvc.perform(get("/api/market/quote")).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value(401));
        }
        verifyNoInteractions(admission);
    }

    @Test
    void authenticatedRequestConsumesUsersQuotaIncludingContextPathAndHead() throws Exception {
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(42L);
            mvc.perform(head("/invest/api/market/quote").contextPath("/invest")).andExpect(status().isOk());
            stp.verify(StpUtil::checkLogin);
        }
        verify(admission).admit(42L);
    }

    @Test
    void matrixParametersCannotBypassQuota() throws Exception {
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(42L);
            mvc.perform(get("/api/market;ignored=value/quote")).andExpect(status().isOk());
        }
        verify(admission).admit(42L);
    }

    @ParameterizedTest
    @EnumSource(value = ResultCode.class, names = {"TOO_MANY_REQUESTS", "SERVICE_UNAVAILABLE"})
    void rejectedQuotaDoesNotReturnMarketData(ResultCode code) throws Exception {
        doThrow(new BusinessException(code)).when(admission).admit(42L);
        try (var stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(42L);
            mvc.perform(get("/api/market/quote")).andExpect(jsonPath("$.code").value(code.getCode()))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
    }

    @Test
    void preflightAndExistingPublicRoutesRemainExempt() throws Exception {
        try (var stp = mockStatic(StpUtil.class)) {
            mvc.perform(options("/api/market/quote")).andExpect(status().isOk());
            mvc.perform(get("/api/auth/login")).andExpect(status().isOk());
            mvc.perform(get("/api/analysis/stream/test")).andExpect(status().isOk());
            stp.verifyNoInteractions();
        }
        verifyNoInteractions(admission);
    }

    @Test
    void unrelatedAuthenticatedApisDoNotConsumeMarketQuota() throws Exception {
        try (var stp = mockStatic(StpUtil.class)) {
            mvc.perform(get("/api/watchlist/stocks")).andExpect(status().isOk());
            stp.verify(StpUtil::checkLogin);
        }
        verifyNoInteractions(admission);
    }

    @Configuration
    @EnableWebMvc
    static class TestConfig {
        @Bean MarketReadAdmissionService admission() { return mock(MarketReadAdmissionService.class); }
        @Bean StubController controller() { return new StubController(); }
    }

    @RestController
    static class StubController {
        @GetMapping({"/api/market/quote", "/api/auth/login", "/api/analysis/stream/test", "/api/watchlist/stocks"})
        public String read() { return "market data"; }
    }
}
