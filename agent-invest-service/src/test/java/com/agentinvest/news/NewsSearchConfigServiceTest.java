package com.agentinvest.news;

import com.agentinvest.common.util.SensitiveDataEncryptor;
import com.agentinvest.news.vo.NewsSearchTestResultVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NewsSearchConfigServiceTest {

    @Test
    void testProvider_doesNotExposeUpstreamExceptionDetails() {
        NewsSearchService newsSearchService = mock(NewsSearchService.class);
        when(newsSearchService.probeProvider("BOCHA"))
                .thenThrow(new IllegalStateException(
                        "upstream rejected https://example.test/search?token=secret-token"));
        NewsSearchConfigService service = new NewsSearchConfigService(
                new NewsSearchConfig(),
                mock(SensitiveDataEncryptor.class),
                newsSearchService);

        NewsSearchTestResultVO result = service.testProvider("BOCHA");

        assertThat(result.getSuccess()).isFalse();
        assertThat(result.getMessage())
                .isEqualTo("连接测试失败，请检查配置或稍后重试")
                .doesNotContain("secret-token", "https://", "upstream");
    }

    @Test
    void connectionProbeUsesCurrentCredentialsEvenWhenTheSameSearchIsCached() {
        NewsSearchConfig config = new NewsSearchConfig();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock();
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenReturn("[{\"title\":\"cached\"}]");
        NewsSearchProvider provider = mock();
        when(provider.providerId()).thenReturn("BOCHA");
        when(provider.isConfigured()).thenReturn(true);
        when(provider.search("贵州茅台 最新消息", "oneWeek", 3))
                .thenThrow(new IllegalStateException("HTTP 401"))
                .thenReturn(List.of());
        NewsSearchService search = new NewsSearchService(config, redis, new ObjectMapper(), List.of(provider));
        NewsSearchConfigService settings = new NewsSearchConfigService(config, mock(), search);

        assertThat(search.search("贵州茅台 最新消息", "oneWeek", 3)).extracting("title").containsExactly("cached");
        clearInvocations(redis, values);
        assertThat(settings.testProvider("BOCHA").getSuccess()).isFalse();
        var empty = settings.testProvider("BOCHA");
        assertThat(empty.getSuccess()).isTrue();
        assertThat(empty.getResultCount()).isZero();
        verifyNoInteractions(redis, values);
    }
}
