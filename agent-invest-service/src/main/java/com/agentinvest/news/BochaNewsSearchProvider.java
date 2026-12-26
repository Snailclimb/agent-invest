package com.agentinvest.news;

import com.agentinvest.security.OutboundHttpClientFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class BochaNewsSearchProvider implements NewsSearchProvider {

    private final NewsSearchConfig config;
    private final ObjectMapper objectMapper;
    private final OutboundHttpClientFactory httpClientFactory;

    public BochaNewsSearchProvider(NewsSearchConfig config, ObjectMapper objectMapper,
                                   OutboundHttpClientFactory httpClientFactory) {
        this.config = config;
        this.objectMapper = objectMapper;
        this.httpClientFactory = httpClientFactory;
    }

    @Override
    public String providerId() {
        return "BOCHA";
    }

    @Override
    public boolean isConfigured() {
        return config.getApiKey() != null && !config.getApiKey().isBlank();
    }

    @Override
    public List<NewsSearchResult> search(String query, String freshness, int limit) {
        URI url = resolveSearchUri();
        Map<String, Object> body = Map.of(
                "query", query,
                "summary", true,
                "freshness", freshness,
                "count", limit
        );

        String payload;
        try {
            payload = objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Bocha request serialization failed", ex);
        }

        log.info("bocha_search_start freshness={} limit={}", freshness, limit);
        SearchHttpResponse response = client().post()
                    .uri(url)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .exchange((request, clientResponse) -> new SearchHttpResponse(
                            clientResponse.getStatusCode().value(),
                            StreamUtils.copyToString(clientResponse.getBody(), StandardCharsets.UTF_8)));
        return handleResponse(response.statusCode(), response.body());
    }

    List<NewsSearchResult> handleResponse(int statusCode, String responseBody) {
        if (statusCode < 200 || statusCode >= 300) {
            throw new IllegalStateException("Bocha search failed with HTTP " + statusCode);
        }
        return parseResponse(responseBody);
    }

    private List<NewsSearchResult> parseResponse(String responseBody) {
        List<NewsSearchResult> results = new ArrayList<>();
        JsonNode items = readResults(objectMapper, responseBody, "/data/webPages/value");
        for (JsonNode item : items) {
            String snippet = getTextOrDefault(item, "summary", getTextOrDefault(item, "snippet", ""));
            results.add(NewsSearchResult.builder()
                    .title(requireResultText(item, "name"))
                    .snippet(snippet)
                    .url(requireResultText(item, "url"))
                    .source(getTextOrDefault(item, "siteName", ""))
                    .publishDate(getTextOrDefault(item, "datePublished", ""))
                    .provider("bocha")
                    .build());
        }
        log.info("bocha_search_parsed count={}", results.size());
        return results;
    }

    private URI resolveSearchUri() {
        String base = config.getBaseUrl() == null || config.getBaseUrl().isBlank()
                ? "https://api.bocha.cn" : config.getBaseUrl();
        return URI.create(base.trim().replaceAll("/+$", "") + "/v1/web-search");
    }

    private RestClient client() {
        Duration timeout = Duration.ofSeconds(config.getRequestTimeoutSeconds());
        return httpClientFactory.restClient(timeout, timeout);
    }

    private record SearchHttpResponse(int statusCode, String body) {
        boolean isSuccessful() {
            return statusCode >= 200 && statusCode < 300;
        }
    }
}
