package com.agentinvest.agent.infrastructure.llm;

import io.agentscope.core.model.ModelHttpException;
import io.agentscope.core.model.transport.HttpTransportException;
import reactor.core.Exceptions;

import java.io.IOException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

/**
 * 识别 AgentScope 包装后的瞬时模型错误，不将所有 SDK/RuntimeException 放入重试白名单。
 * 是否已收到响应由 LlmResilienceDecorator 独立控制，本谓词不能重开流式重试窗口。
 */
public final class LlmRetryExceptionPredicate implements Predicate<Throwable> {

    @Override
    public boolean test(Throwable error) {
        if (error == null || containsCancellationOrFatalError(error)) {
            return false;
        }
        var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        Throwable current = error;
        while (current != null && visited.add(current)) {
            if (current instanceof ModelHttpException http && http.getStatusCode() != null) {
                // HTTP 状态优先于内层 cause，401 即使带 IOException 也不能重试。
                return http.isRetryableHttpStatus();
            }
            if (current instanceof HttpTransportException transport && transport.getStatusCode() != null) {
                return transport.isRetryable();
            }
            if (current instanceof IOException || current instanceof TimeoutException) {
                return true;
            }
            Throwable unwrapped = Exceptions.unwrap(current);
            if (unwrapped != current) {
                current = unwrapped;
            } else if (current instanceof ModelHttpException || current instanceof HttpTransportException
                    || current instanceof CompletionException || current instanceof ExecutionException) {
                // 仅穿透 SDK/异步包装。普通业务 RuntimeException 的 cause 不构成重试授权。
                current = current.getCause();
            } else {
                return false;
            }
        }
        return false;
    }

    private boolean containsCancellationOrFatalError(Throwable error) {
        var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (Throwable current = error; current != null && visited.add(current); current = current.getCause()) {
            if (current instanceof CancellationException || current instanceof InterruptedException
                    || current instanceof Error) {
                return true;
            }
        }
        return false;
    }
}
