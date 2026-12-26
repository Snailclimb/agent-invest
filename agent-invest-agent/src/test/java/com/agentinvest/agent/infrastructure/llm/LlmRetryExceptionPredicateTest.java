package com.agentinvest.agent.infrastructure.llm;

import io.agentscope.core.model.transport.HttpTransportException;
import io.agentscope.extensions.model.openai.exception.OpenAIException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import reactor.core.Exceptions;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

class LlmRetryExceptionPredicateTest {
    private final LlmRetryExceptionPredicate predicate = new LlmRetryExceptionPredicate();

    @ParameterizedTest
    @ValueSource(ints = {429, 500, 502, 503, 504, 599})
    void transientStatusIsRecognizedForBothSdkExceptionForms(int status) {
        assertThat(predicate.test(new OpenAIException("test", status, ""))).isTrue();
        assertThat(predicate.test(new HttpTransportException("test", status, ""))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 408, 422, 600})
    void nonRetryableStatusOverridesNestedIoCause(int status) {
        var error = new OpenAIException("test", status, "");
        error.initCause(new IOException("nested IO must not authorize retry"));
        assertThat(predicate.test(error)).isFalse();
        assertThat(predicate.test(new HttpTransportException("test", status, "", new IOException())))
                .isFalse();
    }

    @Test
    void knownSdkAndAsyncWrappersPreserveNetworkAndTimeoutClassification() {
        var network = new OpenAIException("stream", new HttpTransportException("transport", new IOException()));
        assertThat(predicate.test(network)).isTrue();
        assertThat(predicate.test(new CompletionException(network))).isTrue();
        assertThat(predicate.test(new ExecutionException(network))).isTrue();
        assertThat(predicate.test(Exceptions.propagate(new IOException()))).isTrue();
        assertThat(predicate.test(new OpenAIException("stream", new HttpTransportException("timeout", new SocketTimeoutException()))))
                .isTrue();
        assertThat(predicate.test(new OpenAIException("timeout", new TimeoutException()))).isTrue();
    }

    @Test
    void unknownSdkFailuresAndBusinessRuntimeWrappersAreNotRetried() {
        assertThat(predicate.test(new OpenAIException("unclassified"))).isFalse();
        assertThat(predicate.test(new HttpTransportException("unclassified"))).isFalse();
        assertThat(predicate.test(new OpenAIException("decode", new IllegalArgumentException("bad payload"))))
                .isFalse();
        assertThat(predicate.test(new RuntimeException(new IOException()))).isFalse();
        assertThat(predicate.test(null)).isFalse();
    }

    @Test
    void cancellationInterruptionAndFatalErrorsCannotBeHiddenInsideRetryableWrappers() {
        for (Throwable cause : new Throwable[]{new CancellationException(), new InterruptedException(), new AssertionError()}) {
            var error = new OpenAIException("wrapped", 503, "");
            error.initCause(new HttpTransportException("transport", new IOException(cause)));
            assertThat(predicate.test(error)).isFalse();
            assertThat(predicate.test(cause)).isFalse();
        }
    }

    @Test
    void cyclicCauseChainTerminatesWithoutRetry() {
        var first = new OpenAIException("first");
        var second = new HttpTransportException("second", first);
        first.initCause(second);
        assertThat(predicate.test(first)).isFalse();
    }
}
