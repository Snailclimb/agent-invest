package com.agentinvest.security;

import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpCookieHandling;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Creates outbound RestClient instances with Boot 4.1 address filtering enabled.
 */
@Component
@RequiredArgsConstructor
public class OutboundHttpClientFactory {

    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(15);

    private final OutboundUrlValidator urlValidator;

    public RestClient restClient(Duration connectTimeout, Duration readTimeout) {
        return RestClient.builder()
                .requestFactory(requestFactory(connectTimeout, readTimeout))
                .requestInterceptor((request, body, execution) -> {
                    urlValidator.validateHttpUri(request.getURI(), "出站 HTTP 请求");
                    return execution.execute(request, body);
                })
                .build();
    }

    public void customizeJdkClient(java.net.http.HttpClient.Builder builder) {
        var settings = HttpClientSettings.defaults()
                .withInetAddressFilter(urlValidator.asInetAddressFilter())
                .withRedirects(HttpRedirects.DONT_FOLLOW)
                .withCookieHandling(HttpCookieHandling.DISABLE);
        try (var configured = new org.springframework.boot.http.client.JdkHttpClientBuilder().build(settings)) {
            builder.proxy(configured.proxy().orElse(java.net.http.HttpClient.Builder.NO_PROXY))
                    .followRedirects(java.net.http.HttpClient.Redirect.NEVER);
        }
    }

    public ClientHttpRequestFactory requestFactory(Duration connectTimeout, Duration readTimeout) {
        HttpClientSettings settings = HttpClientSettings.defaults()
                .withCookieHandling(HttpCookieHandling.DISABLE)
                .withRedirects(HttpRedirects.DONT_FOLLOW)
                .withConnectTimeout(connectTimeout != null ? connectTimeout : DEFAULT_CONNECT_TIMEOUT)
                .withReadTimeout(readTimeout != null ? readTimeout : DEFAULT_READ_TIMEOUT)
                .withInetAddressFilter(urlValidator.asInetAddressFilter());
        return ClientHttpRequestFactoryBuilder.jdk().build(settings);
    }
}
