package com.agentinvest.news;

import com.agentinvest.security.OutboundHttpClientFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class DeepSeekNewsSearchProvider implements NewsSearchProvider {

    private static final String SEARCH_URL = "https://api.deepseek.com/v1/tools/search";
    private static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Shanghai");

    private final NewsSearchConfig config;
    private final ObjectMapper objectMapper;
    private final OutboundHttpClientFactory httpClientFactory;

    @Override
    public String providerId() {
        return NewsSearchService.PROVIDER_DEEPSEEK;
    }

    @Override
    public boolean isConfigured() {
        return config.getDeepseekApiKey() != null && !config.getDeepseekApiKey().isBlank();
    }

    @Override
    public List<NewsSearchResult> search(String query, String freshness, int limit) {
        String searchQuery = datedQuery(query, freshness, LocalDate.now(MARKET_ZONE));
        Duration timeout = Duration.ofSeconds(config.getRequestTimeoutSeconds());
        try {
            String payload = objectMapper.writeValueAsString(Map.of(
                    "query", searchQuery, "count", limit, "need_content", false));
            String body = httpClientFactory.restClient(timeout, timeout).post()
                    .uri(SEARCH_URL)
                    .headers(headers -> headers.setBearerAuth(config.getDeepseekApiKey()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .onStatus(status -> !status.is2xxSuccessful(), (request, response) -> {
                        throw new IllegalStateException("DeepSeek search HTTP " + response.getStatusCode().value());
                    })
                    .body(String.class);
            JsonNode items = readResults(objectMapper, body, "/results");
            List<NewsSearchResult> results = new ArrayList<>();
            for (JsonNode item : items) {
                results.add(NewsSearchResult.builder()
                        .title(requireResultText(item, "title"))
                        .url(requireResultText(item, "url"))
                        .snippet(getTextOrDefault(item, "summary", getTextOrDefault(item, "snippet", "")))
                        .source(getTextOrDefault(item, "site_name", ""))
                        .publishDate(getTextOrDefault(item, "date", ""))
                        .provider("deepseek")
                        .build());
            }
            return results;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("DeepSeek search JSON processing failed", ex);
        }
    }

    static String datedQuery(String query, String freshness, LocalDate today) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("DeepSeek search requires a query");
        }
        LocalDate after = switch (freshness) {
            case "oneDay" -> today.minusDays(1);
            case "oneWeek" -> today.minusWeeks(1);
            case "oneMonth" -> today.minusMonths(1);
            case "noLimit" -> null;
            default -> throw new IllegalArgumentException("Unsupported DeepSeek search freshness");
        };
        String text = query.strip();
        if (after != null) {
            text += " after:" + after + " before:" + today.plusDays(1);
        }
        if (text.codePointCount(0, text.length()) > 128) {
            throw new IllegalArgumentException("DeepSeek search query exceeds 128 characters");
        }
        return text;
    }
}
