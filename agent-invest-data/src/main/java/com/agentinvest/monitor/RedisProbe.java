package com.agentinvest.monitor;

import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class RedisProbe implements InfrastructureProbe {
    private final RedisConnectionFactory connectionFactory;

    public RedisProbe(RedisConnectionFactory connectionFactory) {
        this.connectionFactory = connectionFactory;
    }

    @Override public String id() { return "redis"; }
    @Override public String label() { return "Redis"; }

    @Override
    public ProbeResult check() {
        try (var connection = connectionFactory.getConnection()) {
            boolean healthy = "PONG".equalsIgnoreCase(connection.ping());
            return new ProbeResult(healthy ? "UP" : "DOWN", healthy ? "OK" : "PING_FAILED",
                    "应用 Redis 客户端 PING；未验证读写权限", Map.of());
        } catch (RuntimeException exception) {
            return new ProbeResult("DOWN", "PING_FAILED", "应用 Redis 客户端 PING；未验证读写权限", Map.of());
        }
    }
}
