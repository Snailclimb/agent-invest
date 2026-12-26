package com.agentinvest.agent.infrastructure.llm;

import com.agentinvest.security.OutboundHttpClientFactory;
import com.agentinvest.security.OutboundUrlValidator;
import io.agentscope.core.model.transport.HttpRequest;
import io.agentscope.core.model.transport.HttpResponse;
import io.agentscope.core.model.transport.HttpTransport;
import io.agentscope.core.model.transport.HttpTransportException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.util.StreamUtils;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.FluxSink;
import reactor.core.scheduler.Schedulers;

/**
 * AgentScope HTTP transport backed by the project's outbound security boundary.
 */
public class AgentScopeHttpTransport implements HttpTransport {

    private static final String STREAM_FORMAT_HEADER = "X-AgentScope-Stream-Format";
    private static final String STREAM_FORMAT_NDJSON = "ndjson";
    private static final String SSE_DATA_PREFIX = "data:";
    static final String SSE_DONE_MARKER = "[DONE]";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(120);

    private final ClientHttpRequestFactory requestFactory;
    private final OutboundUrlValidator outboundUrlValidator;

    public AgentScopeHttpTransport(OutboundHttpClientFactory httpClientFactory,
                                   OutboundUrlValidator outboundUrlValidator) {
        this(httpClientFactory.requestFactory(CONNECT_TIMEOUT, READ_TIMEOUT), outboundUrlValidator);
    }

    AgentScopeHttpTransport(ClientHttpRequestFactory requestFactory,
                            OutboundUrlValidator outboundUrlValidator) {
        this.requestFactory = requestFactory;
        this.outboundUrlValidator = outboundUrlValidator;
    }

    @Override
    public HttpResponse execute(HttpRequest request) throws HttpTransportException {
        try (ClientHttpResponse response = executeRequest(request)) {
            String body = readBody(response);
            if (!response.getStatusCode().is2xxSuccessful()) {
                throw new HttpTransportException(
                        "LLM HTTP request failed",
                        response.getStatusCode().value(),
                        body);
            }
            return HttpResponse.builder()
                    .statusCode(response.getStatusCode().value())
                    .headers(flattenHeaders(response.getHeaders()))
                    .body(body)
                    .build();
        } catch (IOException ex) {
            throw new HttpTransportException("LLM HTTP request failed", ex);
        }
    }

    @Override
    public Flux<String> stream(HttpRequest request) {
        return Flux.defer(() -> openStream(request))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private Flux<String> openStream(HttpRequest request) {
        ClientHttpResponse response;
        try {
            response = executeRequest(request);
            if (!response.getStatusCode().is2xxSuccessful()) {
                try (response) {
                    String body = readBody(response);
                    return Flux.error(new HttpTransportException(
                            "LLM HTTP stream failed",
                            response.getStatusCode().value(),
                            body));
                }
            }
        } catch (IOException exception) {
            return Flux.error(new HttpTransportException("LLM HTTP stream failed", exception));
        }

        boolean ndjson = STREAM_FORMAT_NDJSON.equals(
                request.getHeaders().get(STREAM_FORMAT_HEADER));
        AtomicBoolean closed = new AtomicBoolean();
        Runnable closeResponse = () -> {
            if (closed.compareAndSet(false, true)) {
                response.close();
            }
        };

        return Flux.create(sink -> {
            Disposable readTask = Schedulers.boundedElastic().schedule(
                    () -> readStream(response, ndjson, sink, closeResponse));
            sink.onCancel(() -> {
                closeResponse.run();
                readTask.dispose();
            });
            sink.onDispose(() -> {
                closeResponse.run();
                readTask.dispose();
            });
        });
    }

    private void readStream(
            ClientHttpResponse response,
            boolean ndjson,
            FluxSink<String> sink,
            Runnable closeResponse) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.getBody(), StandardCharsets.UTF_8))) {
            while (!sink.isCancelled()) {
                String line = reader.readLine();
                if (line == null) {
                    sink.complete();
                    return;
                }
                String payload = extractStreamPayload(line, ndjson);
                if (payload == null) {
                    continue;
                }
                if (SSE_DONE_MARKER.equals(payload)) {
                    sink.complete();
                    return;
                }
                sink.next(payload);
            }
        } catch (IOException exception) {
            if (!sink.isCancelled()) {
                sink.error(new HttpTransportException("LLM HTTP stream read failed", exception));
            }
        } finally {
            closeResponse.run();
        }
    }

    @Override
    public void close() {
        // ClientHttpRequestFactory manages per-request resources.
    }

    private ClientHttpResponse executeRequest(HttpRequest request) throws IOException {
        URI uri = outboundUrlValidator.validateHttpUrl(request.getUrl(), "AgentScope LLM 请求");
        HttpMethod method = HttpMethod.valueOf(request.getMethod());
        ClientHttpRequest clientRequest = requestFactory.createRequest(uri, method);
        applyHeaders(clientRequest.getHeaders(), request.getHeaders());
        if (request.getBody() != null) {
            StreamUtils.copy(request.getBody(), StandardCharsets.UTF_8, clientRequest.getBody());
        }
        return clientRequest.execute();
    }

    private void applyHeaders(HttpHeaders targetHeaders, Map<String, String> sourceHeaders) {
        if (sourceHeaders == null || sourceHeaders.isEmpty()) {
            return;
        }
        sourceHeaders.forEach((name, value) -> {
            if (name != null && value != null && !name.isBlank()) {
                targetHeaders.set(name, value);
            }
        });
    }

    private String readBody(ClientHttpResponse response) throws IOException {
        return StreamUtils.copyToString(response.getBody(), StandardCharsets.UTF_8);
    }

    static String extractStreamPayload(String line, boolean ndjson) {
        if (line == null) {
            return null;
        }
        if (ndjson) {
            String payload = line.trim();
            return payload.isEmpty() ? null : payload;
        }
        if (!line.startsWith(SSE_DATA_PREFIX)) {
            return null;
        }
        String payload = line.substring(SSE_DATA_PREFIX.length()).trim();
        return payload.isEmpty() ? null : payload;
    }

    private Map<String, String> flattenHeaders(HttpHeaders headers) {
        return headers.toSingleValueMap();
    }
}
