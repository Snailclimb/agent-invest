package com.agentinvest.common.util;

import org.slf4j.LoggerFactory;

import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 线程工厂工具类
 * 提供带命名前缀和未捕获异常处理的线程工厂
 */
public final class ThreadFactoryUtils {

    private ThreadFactoryUtils() {}

    public static ThreadFactory create(String namePrefix) {
        AtomicInteger counter = new AtomicInteger(0);
        return runnable -> {
            Thread thread = new Thread(runnable);
            thread.setName(namePrefix + "-" + counter.getAndIncrement());
            thread.setUncaughtExceptionHandler((t, e) ->
                    LoggerFactory.getLogger(ThreadFactoryUtils.class)
                            .error("thread_pool_uncaught_exception thread={}", t.getName(), e));
            return thread;
        };
    }
}
