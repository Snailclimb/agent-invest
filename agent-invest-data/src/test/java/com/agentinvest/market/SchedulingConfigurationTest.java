package com.agentinvest.market;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import static org.assertj.core.api.Assertions.assertThat;

class SchedulingConfigurationTest {
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    static class Probe {
        final CountDownLatch waiting = new CountDownLatch(1);
        final CountDownLatch tick = new CountDownLatch(1);

        @Scheduled(fixedDelay = 10)
        public void tick() {
            if (waiting.getCount() == 0 && Thread.currentThread().getName().startsWith("periodic-")) tick.countDown();
        }
    }

    @Test
    void saturatedBatchPoolLeavesPeriodicTriggersRunning() throws InterruptedException {
        try (var context = new AnnotationConfigApplicationContext(SchedulingConfiguration.class, Probe.class)) {
            var probe = context.getBean(Probe.class);
            var batch = context.getBean("batchTaskScheduler", ThreadPoolTaskScheduler.class);
            var workers = new CountDownLatch(batch.getScheduledThreadPoolExecutor().getCorePoolSize());
            var release = new CountDownLatch(1);
            try {
                for (int i = 0, n = (int) workers.getCount(); i < n; i++) {
                    batch.execute(() -> {
                        workers.countDown();
                        try {
                            release.await();
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                        }
                    });
                }
                assertThat(workers.await(5, TimeUnit.SECONDS)).isTrue();
                probe.waiting.countDown();
                assertThat(probe.tick.await(5, TimeUnit.SECONDS)).isTrue();
            } finally {
                release.countDown();
            }
        }
    }
}
