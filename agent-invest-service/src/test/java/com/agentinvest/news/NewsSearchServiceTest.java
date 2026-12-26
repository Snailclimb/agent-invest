package com.agentinvest.news;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NewsSearchServiceTest {

    @Test
    void deepseekCanBeSelectedByStrategyOrGlobalDefaultWhileAutoKeepsItsPriority() {
        NewsSearchConfig config = new NewsSearchConfig();
        config.setDefaultProvider("DEEPSEEK");
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        NewsSearchProvider bocha = configuredProvider("BOCHA");
        NewsSearchProvider tavily = configuredProvider("TAVILY");
        NewsSearchProvider deepseek = configuredProvider("DEEPSEEK");
        NewsSearchService service = new NewsSearchService(config, redis, new ObjectMapper(),
                List.of(bocha, tavily, deepseek));

        assertEquals("DEEPSEEK", service.search("q", "noLimit", 1).getFirst().getProvider());
        assertEquals("TAVILY", service.search("q", "noLimit", 1, "AUTO").getFirst().getProvider());
        when(tavily.isConfigured()).thenReturn(false);
        assertEquals("BOCHA", service.search("q", "noLimit", 1, "AUTO").getFirst().getProvider());
        when(bocha.isConfigured()).thenReturn(false);
        assertThrows(IllegalStateException.class, () -> service.search("q", "noLimit", 1, "AUTO"));
        config.setDefaultProvider("BOCHA");
        assertEquals("DEEPSEEK", service.search("q", "noLimit", 1, "DEEPSEEK").getFirst().getProvider());
        when(deepseek.isConfigured()).thenReturn(false);
        assertThrows(IllegalStateException.class, () -> service.search("q", "noLimit", 1, "DEEPSEEK"));
    }

    private NewsSearchProvider configuredProvider(String id) {
        NewsSearchProvider provider = mock(NewsSearchProvider.class);
        when(provider.providerId()).thenReturn(id);
        when(provider.isConfigured()).thenReturn(true);
        when(provider.search("q", "noLimit", 1))
                .thenReturn(List.of(NewsSearchResult.builder().provider(id).build()));
        return provider;
    }

    @Test
    void search_fallsBackToProviderWhenRedisReadFails() {
        NewsSearchConfig config = new NewsSearchConfig();
        config.setApiKey("configured");
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenThrow(new IllegalStateException("redis unavailable"));
        NewsSearchResult expected = NewsSearchResult.builder().title("result").build();
        NewsSearchProvider provider = new NewsSearchProvider() {
            public String providerId() { return "BOCHA"; }
            public boolean isConfigured() { return true; }
            public List<NewsSearchResult> search(String q, String f, int l) { return List.of(expected); }
        };

        NewsSearchService service = new NewsSearchService(config, redis, new ObjectMapper(), List.of(provider));

        assertEquals(List.of(expected), service.search("query", "noLimit", 1));
    }
}
