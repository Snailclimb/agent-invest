package com.agentinvest.agent.core.model;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 一次逻辑模型调用的观测上下文，通过 Reactor Context 显式传递。
 * 尝试数只统计通过韧性准入后进入 Model.stream 的次数，不等同于供应商已接收的 HTTP 数。
 */
public final class LlmInvocationTrace {

    private final String callId = UUID.randomUUID().toString();
    private final AtomicInteger attempts = new AtomicInteger();
    private final AtomicInteger failedAttempts = new AtomicInteger();

    public String callId() {
        return callId;
    }

    public int startAttempt() {
        return attempts.incrementAndGet();
    }

    /** 记录模型流的 onError；下游取消和准入拒绝不属于此计数。 */
    public void failAttempt() {
        failedAttempts.incrementAndGet();
    }

    public int attempts() {
        return attempts.get();
    }

    public int failedAttempts() {
        return failedAttempts.get();
    }
}
