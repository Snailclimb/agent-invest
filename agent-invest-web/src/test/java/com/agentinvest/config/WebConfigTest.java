package com.agentinvest.config;

import org.junit.jupiter.api.Test;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebConfigTest {

    @Test
    void registersOnlyExplicitlyConfiguredOrigins() {
        WebConfig webConfig = new WebConfig(new String[]{
                "http://localhost:3000",
                "https://app.example.com"
        });
        InspectableCorsRegistry registry = new InspectableCorsRegistry();

        webConfig.addCorsMappings(registry);

        CorsConfiguration configuration = registry.configurations().get("/api/**");
        assertThat(configuration).isNotNull();
        assertThat(configuration.getAllowedOrigins())
                .containsExactly("http://localhost:3000", "https://app.example.com");
        assertThat(configuration.getAllowedOriginPatterns()).isNullOrEmpty();
        assertThat(configuration.getAllowCredentials()).isTrue();
    }

    @Test
    void rejectsWildcardOriginConfiguration() {
        assertThatThrownBy(() -> new WebConfig(new String[]{"*"}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("explicit HTTP or HTTPS origin");
    }

    private static final class InspectableCorsRegistry extends CorsRegistry {

        private Map<String, CorsConfiguration> configurations() {
            return getCorsConfigurations();
        }
    }
}
