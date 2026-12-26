package com.agentinvest.agent.infrastructure.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.agentinvest.security.OutboundUrlValidator;
import io.agentscope.core.model.transport.HttpRequest;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import reactor.core.Disposable;

class AgentScopeHttpTransportTest {

    @Test
    void extractStreamPayloadShouldUnwrapSseDataLine() {
        assertEquals("{\"choices\":[]}", AgentScopeHttpTransport.extractStreamPayload(
                "data: {\"choices\":[]}", false));
    }

    @Test
    void extractStreamPayloadShouldRecognizeDoneMarker() {
        assertEquals(AgentScopeHttpTransport.SSE_DONE_MARKER,
                AgentScopeHttpTransport.extractStreamPayload("data: [DONE]", false));
    }

    @Test
    void extractStreamPayloadShouldSkipNonDataSseLines() {
        assertNull(AgentScopeHttpTransport.extractStreamPayload("", false));
        assertNull(AgentScopeHttpTransport.extractStreamPayload(": keep-alive", false));
        assertNull(AgentScopeHttpTransport.extractStreamPayload("event: message", false));
        assertNull(AgentScopeHttpTransport.extractStreamPayload("data:", false));
    }

    @Test
    void extractStreamPayloadShouldPassThroughNdjsonLines() {
        assertEquals("{\"choices\":[]}", AgentScopeHttpTransport.extractStreamPayload(
                "  {\"choices\":[]}  ", true));
        assertNull(AgentScopeHttpTransport.extractStreamPayload("   ", true));
    }

    @Test
    void cancellingStreamClosesTheUnderlyingHttpResponse() throws Exception {
        ClientHttpRequestFactory requestFactory = mock(ClientHttpRequestFactory.class);
        OutboundUrlValidator urlValidator = mock(OutboundUrlValidator.class);
        ClientHttpRequest clientRequest = mock(ClientHttpRequest.class);
        ClientHttpResponse response = mock(ClientHttpResponse.class);
        BlockingInputStream responseBody = new BlockingInputStream();
        URI uri = URI.create("https://llm.example.test/stream");

        when(urlValidator.validateHttpUrl(uri.toString(), "AgentScope LLM 请求")).thenReturn(uri);
        when(requestFactory.createRequest(uri, HttpMethod.POST)).thenReturn(clientRequest);
        when(clientRequest.execute()).thenReturn(response);
        when(response.getStatusCode()).thenReturn(HttpStatus.OK);
        when(response.getBody()).thenReturn(responseBody);
        doAnswer(ignored -> {
            responseBody.close();
            return null;
        }).when(response).close();

        HttpRequest request = mock(HttpRequest.class);
        when(request.getUrl()).thenReturn(uri.toString());
        when(request.getMethod()).thenReturn("POST");
        when(request.getHeaders()).thenReturn(Map.of());
        when(request.getBody()).thenReturn(null);

        AgentScopeHttpTransport transport = new AgentScopeHttpTransport(requestFactory, urlValidator);
        Disposable subscription = transport.stream(request).subscribe();
        assertTrue(responseBody.awaitRead(Duration.ofSeconds(1)));

        subscription.dispose();

        assertTrue(responseBody.awaitClosed(Duration.ofSeconds(1)));
    }

    private static final class BlockingInputStream extends InputStream {

        private final CountDownLatch readStarted = new CountDownLatch(1);
        private final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public int read() throws IOException {
            readStarted.countDown();
            try {
                closed.await();
                return -1;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", exception);
            }
        }

        @Override
        public void close() {
            closed.countDown();
        }

        private boolean awaitRead(Duration timeout) throws InterruptedException {
            return readStarted.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }

        private boolean awaitClosed(Duration timeout) throws InterruptedException {
            return closed.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }
    }
}
