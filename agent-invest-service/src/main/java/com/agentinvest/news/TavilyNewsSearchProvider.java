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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class TavilyNewsSearchProvider implements NewsSearchProvider {

    private final NewsSearchConfig config;
    private final ObjectMapper objectMapper;
    private final OutboundHttpClientFactory httpClientFactory;

    public TavilyNewsSearchProvider(NewsSearchConfig config, ObjectMapper objectMapper,
                                    OutboundHttpClientFactory httpClientFactory) {
        this.config = config;
        this.objectMapper = objectMapper;
        this.httpClientFactory = httpClientFactory;
    }

    @Override
    public String providerId() {
        return "TAVILY";
    }

    @Override
    public boolean isConfigured() {
        return config.getTavilyApiKey() != null && !config.getTavilyApiKey().isBlank();
    }

    @Override
    public List<NewsSearchResult> search(String query, String freshness, int limit) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", query);
        body.put("search_depth", normalizeSearchDepth(config.getTavilySearchDepth()));
        body.put("topic", "finance");
        body.put("max_results", limit);
        body.put("include_answer", false);
        body.put("include_raw_content", false);
        String timeRange = toTavilyTimeRange(freshness);
        if (timeRange != null) {
            body.put("time_range", timeRange);
        }

        String payload;
        URI uri;
        try {
            payload = objectMapper.writeValueAsString(body);
            uri = resolveSearchUri();
        } catch (RuntimeException | JsonProcessingException ex) {
            throw new IllegalStateException("Tavily request build failed", ex);
        }

        log.info("tavily_search_start freshness={} limit={}", freshness, limit);
        SearchHttpResponse response = client().post()
                    .uri(uri)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.getTavilyApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .exchange((request, clientResponse) -> new SearchHttpResponse(
                            clientResponse.getStatusCode().value(),
                            StreamUtils.copyToString(clientResponse.getBody(), StandardCharsets.UTF_8)));
        return handleResponse(response.statusCode(), response.body());
    }

    List<NewsSearchResult> handleResponse(int statusCode, String responseBody) {
        if (statusCode < 200 || statusCode >= 300) {
            throw new IllegalStateException("Tavily search failed with HTTP " + statusCode);
        }
        return parseResponse(responseBody);
    }

    private URI resolveSearchUri() {
        String base = config.getTavilyBaseUrl() == null || config.getTavilyBaseUrl().isBlank()
                ? "https://api.tavily.com" : config.getTavilyBaseUrl();
        String trimmed = base.trim();
        if (trimmed.endsWith("/search")) {
            return URI.create(trimmed);
        }
        return URI.create(trimmed.replaceAll("/+$", "") + "/search");
    }

    private List<NewsSearchResult> parseResponse(String responseBody) {
        List<NewsSearchResult> results = new ArrayList<>();
        JsonNode items = readResults(objectMapper, responseBody, "/results");
        for (JsonNode item : items) {
            String url = requireResultText(item, "url");
            results.add(NewsSearchResult.builder()
                    .title(requireResultText(item, "title"))
                    .snippet(getTextOrDefault(item, "content", ""))
                    .url(url)
                    .source(hostOf(url))
                    .publishDate(getTextOrDefault(item, "published_date", ""))
                    .provider("tavily")
                    .build());
        }
        log.info("tavily_search_parsed count={}", results.size());
        return results;
    }

    private String toTavilyTimeRange(String freshness) {
        if (freshness == null || freshness.isBlank() || "noLimit".equalsIgnoreCase(freshness)) {
            return null;
        }
        return switch (freshness) {
            case "oneDay" -> "day";
            case "oneWeek" -> "week";
            case "oneMonth" -> "month";
            case "oneYear" -> "year";
            default -> null;
        };
    }

    private String normalizeSearchDepth(String raw) {
        if (raw == null || raw.isBlank()) {
            return "basic";
        }
        return switch (raw.trim()) {
            case "advanced", "basic", "fast", "ultra-fast" -> raw.trim();
            default -> "basic";
        };
    }

    private String hostOf(String url) {
        try {
            if (url == null || url.isBlank()) {
                return "";
            }
            String host = URI.create(url).getHost();
            return host == null ? "" : host;
        } catch (IllegalArgumentException ex) {
            return "";
        }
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
