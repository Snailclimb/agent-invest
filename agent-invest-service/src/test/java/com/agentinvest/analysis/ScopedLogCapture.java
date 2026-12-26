package com.agentinvest.analysis;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

/** 仅在故障注入测试作用域内捕获日志，退出后恢复控制台传播。 */
final class ScopedLogCapture implements AutoCloseable {
    private final Logger logger;
    private final boolean additive;
    final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    ScopedLogCapture(Class<?> type) {
        logger = (Logger) LoggerFactory.getLogger(type);
        additive = logger.isAdditive();
        appender.start();
        logger.addAppender(appender);
        logger.setAdditive(false);
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
        logger.setAdditive(additive);
        appender.stop();
    }
}
