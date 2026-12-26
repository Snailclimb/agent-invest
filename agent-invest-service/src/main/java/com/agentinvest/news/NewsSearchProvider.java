package com.agentinvest.news;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Pluggable news/search provider behind the stable search_stock_news tool.
 */
public interface NewsSearchProvider {

    String providerId();

    boolean isConfigured();

    List<NewsSearchResult> search(String query, String freshness, int limit);

    default JsonNode readResults(ObjectMapper mapper, String body, String pointer) {
        if (body == null || body.isBlank()) {
            throw new IllegalStateException(providerId() + " returned an empty response body");
        }
        try {
            JsonNode root = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(body);
            JsonNode results = root.at(pointer);
            if (!results.isArray()) {
                throw new IllegalStateException(providerId() + " response requires an array at " + pointer);
            }
            return results;
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(providerId() + " returned invalid JSON", ex);
        }
    }

    default String requireResultText(JsonNode item, String field) {
        String text = item.path(field).textValue();
        if (text == null || text.isBlank()) {
            throw new IllegalStateException(providerId() + " search result requires a nonblank " + field);
        }
        return text;
    }

    default String getTextOrDefault(JsonNode node, String field, String defaultValue) {
        JsonNode value = node.get(field);
        return (value != null && !value.isNull() && !value.asText().isBlank())
                ? value.asText() : defaultValue;
    }
}
