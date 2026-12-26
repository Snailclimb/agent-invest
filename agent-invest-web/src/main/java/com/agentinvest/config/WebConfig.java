package com.agentinvest.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.net.URI;
import java.util.Arrays;
import java.util.Locale;

/**
 * Web 配置
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final String[] allowedOrigins;

    public WebConfig(@Value("${app.web.cors.allowed-origins}") String[] allowedOrigins) {
        this.allowedOrigins = validateOrigins(allowedOrigins);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
            .allowedOrigins(allowedOrigins)
            .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
            .allowedHeaders("*")
            .allowCredentials(true)
            .maxAge(3600);
    }

    private static String[] validateOrigins(String[] origins) {
        if (origins == null) {
            throw invalidOriginConfiguration();
        }
        String[] validatedOrigins = Arrays.stream(origins)
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .map(WebConfig::validateOrigin)
                .distinct()
                .toArray(String[]::new);
        if (validatedOrigins.length == 0) {
            throw invalidOriginConfiguration();
        }
        return validatedOrigins;
    }

    private static String validateOrigin(String origin) {
        URI uri;
        try {
            uri = URI.create(origin);
        } catch (IllegalArgumentException exception) {
            throw invalidOriginConfiguration();
        }
        String scheme = uri.getScheme();
        boolean httpScheme = scheme != null
                && ("http".equals(scheme.toLowerCase(Locale.ROOT))
                || "https".equals(scheme.toLowerCase(Locale.ROOT)));
        boolean originOnly = uri.getHost() != null
                && uri.getUserInfo() == null
                && uri.getQuery() == null
                && uri.getFragment() == null
                && (uri.getPath() == null || uri.getPath().isEmpty());
        if (!httpScheme || !originOnly) {
            throw invalidOriginConfiguration();
        }
        return origin;
    }

    private static IllegalArgumentException invalidOriginConfiguration() {
        return new IllegalArgumentException(
                "CORS origins must be explicit HTTP or HTTPS origin values without wildcards or paths");
    }
}
