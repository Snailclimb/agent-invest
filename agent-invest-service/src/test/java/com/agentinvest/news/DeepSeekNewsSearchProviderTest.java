package com.agentinvest.news;

import com.agentinvest.security.OutboundHttpClientFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class DeepSeekNewsSearchProviderTest {

    private static final String URL = "https://api.deepseek.com/v1/tools/search";
    private MockRestServiceServer server;
    private DeepSeekNewsSearchProvider provider;

    @BeforeEach
    void setUp() {
        var config = new NewsSearchConfig();
        config.setDeepseekApiKey("search-test-key");
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        var factory = mock(OutboundHttpClientFactory.class);
        var timeout = Duration.ofSeconds(config.getRequestTimeoutSeconds());
        when(factory.restClient(timeout, timeout)).thenReturn(builder.build());
        provider = new DeepSeekNewsSearchProvider(config, new ObjectMapper(), factory);
    }

    @Test
    void sendsIndependentSearchRequestAndMapsResults() {
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer search-test-key"))
                .andExpect(content().json("""
                        {"query":"贵州茅台 600519 公告 site:sse.com.cn","count":5,"need_content":false}
                        """, org.springframework.test.json.JsonCompareMode.STRICT))
                .andRespond(withSuccess("""
                        {"results":[
                          {"title":"公告","url":"https://example.test/a","summary":"长摘要","snippet":"短摘要",
                           "site_name":"披露网站","date":"2026-12-02T00:00:00Z"},
                          {"title":"转载","url":"https://example.test/b","summary":null,"snippet":"短摘要"}]}
                        """, MediaType.APPLICATION_JSON));

        var results = provider.search("贵州茅台 600519 公告 site:sse.com.cn", "noLimit", 5);
        assertThat(results).hasSize(2);
        assertThat(results.getFirst()).isEqualTo(NewsSearchResult.builder()
                .title("公告").url("https://example.test/a").snippet("长摘要")
                .source("披露网站").publishDate("2026-12-02T00:00:00Z").provider("deepseek").build());
        assertThat(results.getLast().getSnippet()).isEqualTo("短摘要");
        assertThat(results.getLast().getPublishDate()).isEmpty();
        server.verify();
    }

    @Test
    void onlyValidEmptyArrayIsASuccessfulEmptySearch() {
        server.expect(requestTo(URL)).andRespond(withSuccess("{\"results\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withSuccess("{\"results\":[{}]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withSuccess("invalid", MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        assertThat(provider.search("茅台", "oneWeek", 1)).isEmpty();
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> provider.search("茅台", "oneWeek", 1)).isInstanceOf(IllegalStateException.class);
        }
        server.verify();
    }

    @Test
    void translatesRelativeDatesAndValidatesUnicodeLengthIncludingOperators() {
        var today = LocalDate.of(2026, 12, 3);
        assertThat(DeepSeekNewsSearchProvider.datedQuery("茅台", "oneDay", today))
                .isEqualTo("茅台 after:2026-12-02 before:2026-12-04");
        assertThat(DeepSeekNewsSearchProvider.datedQuery("茅台", "oneWeek", today))
                .isEqualTo("茅台 after:2026-11-26 before:2026-12-04");
        assertThat(DeepSeekNewsSearchProvider.datedQuery("茅台", "oneMonth", today))
                .isEqualTo("茅台 after:2026-11-03 before:2026-12-04");
        String maxQuery = "𠀀".repeat(128);
        assertThat(DeepSeekNewsSearchProvider.datedQuery(maxQuery, "noLimit", today)).isEqualTo(maxQuery);
        assertThatThrownBy(() -> provider.search(maxQuery, "oneDay", 1)).isInstanceOf(IllegalArgumentException.class);
        server.verify();
    }
}
