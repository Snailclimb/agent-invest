package com.agentinvest.security;
import java.net.URI;
import java.net.http.HttpClient;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class OutboundSdkClientTest {
    @Test void sdkCustomizationUsesBootFilteringAndDisablesRedirects() {
        var validator = new OutboundUrlValidator(new OutboundHttpSecurityProperties());
        var builder = HttpClient.newBuilder();
        new OutboundHttpClientFactory(validator).customizeJdkClient(builder);
        try (var client = builder.build()) {
            assertThat(client.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
            assertThatThrownBy(() -> client.proxy().orElseThrow().select(URI.create("http://127.0.0.1/test")))
                    .isInstanceOf(RuntimeException.class);
        }
    }
}
