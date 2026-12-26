package com.agentinvest.analysis.verification;

import java.util.concurrent.atomic.AtomicBoolean;

/** 单次批次的永久失效信号，由协调器显式传入；不代表数据库 fencing token。 */
final class VerificationRunControl {
    private final AtomicBoolean active = new AtomicBoolean(true);

    boolean isActive() {
        return active.get();
    }

    void invalidate() {
        active.set(false);
    }

    void checkActive() {
        if (!isActive()) {
            throw new LeaseLostException();
        }
    }

    static final class LeaseLostException extends RuntimeException {
        LeaseLostException() {
            super("verification lease lost");
        }
    }
}
