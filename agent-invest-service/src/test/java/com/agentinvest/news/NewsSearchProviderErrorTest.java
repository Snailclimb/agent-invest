package com.agentinvest.news;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.agentinvest.security.OutboundHttpClientFactory;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class NewsSearchProviderErrorTest {

    @Test
    void bocha_non2xxAndInvalidJsonAreErrors() {
        BochaNewsSearchProvider provider = new BochaNewsSearchProvider(
                new NewsSearchConfig(), new ObjectMapper(), null);
        assertThrows(IllegalStateException.class, () -> provider.handleResponse(500, "upstream error"));
        assertThrows(IllegalStateException.class, () -> provider.handleResponse(200, "not-json"));
    }

    @Test
    void tavily_non2xxAndInvalidJsonAreErrors() {
        TavilyNewsSearchProvider provider = new TavilyNewsSearchProvider(
                new NewsSearchConfig(), new ObjectMapper(), null);
        assertThrows(IllegalStateException.class, () -> provider.handleResponse(429, "rate limited"));
        assertThrows(IllegalStateException.class, () -> provider.handleResponse(200, "not-json"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"BOCHA", "TAVILY", "DEEPSEEK"})
    void onlyAValidArrayCanProduceSearchResults(String providerId) {
        var config = new NewsSearchConfig();
        config.setApiKey("test");
        config.setTavilyApiKey("test");
        config.setDeepseekApiKey("test");
        var mapper = new ObjectMapper();
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var factory = mock(OutboundHttpClientFactory.class);
        var timeout = Duration.ofSeconds(config.getRequestTimeoutSeconds());
        when(factory.restClient(timeout, timeout)).thenReturn(builder.build());
        NewsSearchProvider provider = switch (providerId) {
            case "BOCHA" -> new BochaNewsSearchProvider(config, mapper, factory);
            case "TAVILY" -> new TavilyNewsSearchProvider(config, mapper, factory);
            case "DEEPSEEK" -> new DeepSeekNewsSearchProvider(config, mapper, factory);
            default -> throw new AssertionError(providerId);
        };
        String envelope = providerId.equals("BOCHA") ? "{\"data\":{\"webPages\":{\"value\":%s}}}" : "{\"results\":%s}";
        String title = providerId.equals("BOCHA") ? "name" : "title";
        String validItem = "{\"" + title + "\":\"公告\",\"url\":\"https://example.test/a\"}";
        List<String> invalid = List.of("", "not-json", "null", "{}", envelope.formatted("{}"),
                envelope.formatted("null"), envelope.formatted("[]") + "{}",
                envelope.formatted("[" + validItem + ",{}]"),
                envelope.formatted("[{\"" + title + "\":42,\"url\":\"u\"}]"),
                envelope.formatted("[{\"" + title + "\":\"公告\",\"url\":\" \"}]"));
        server.expect(method(HttpMethod.POST)).andRespond(withSuccess(envelope.formatted("[" + validItem + "]"), MediaType.APPLICATION_JSON));
        server.expect(method(HttpMethod.POST)).andRespond(withSuccess(envelope.formatted("[]"), MediaType.APPLICATION_JSON));
        for (String body : invalid) {
            server.expect(method(HttpMethod.POST)).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        }

        assertEquals("公告", provider.search("q", "oneWeek", 3).getFirst().getTitle());
        assertEquals(List.of(), provider.search("q", "oneWeek", 3));
        for (String body : invalid) {
            assertThrows(IllegalStateException.class, () -> provider.search("q", "oneWeek", 3), body);
        }
        server.verify();
    }
}
