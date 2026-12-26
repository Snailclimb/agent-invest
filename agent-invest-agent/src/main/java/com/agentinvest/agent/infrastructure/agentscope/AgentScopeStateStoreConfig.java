package com.agentinvest.agent.infrastructure.agentscope;

import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.extensions.redis.state.RedisAgentStateStore;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * AgentScope runtime state store configuration.
 */
@Slf4j
@Configuration
public class AgentScopeStateStoreConfig {

    private static final String STORE_TYPE_REDIS = "redis";
    private static final String STORE_TYPE_MEMORY = "memory";

    @Bean(destroyMethod = "close")
    public AgentStateStore agentScopeAgentStateStore(
            @Value("${agentinvest.agentscope.state-store.type:redis}") String storeType,
            @Value("${agentinvest.agentscope.state-store.key-prefix:agentinvest:agentscope:state:}")
                    String keyPrefix,
            @Value("${spring.data.redis.url:}") String redisUrl,
            @Value("${spring.data.redis.host:localhost}") String redisHost,
            @Value("${spring.data.redis.port:6379}") int redisPort,
            @Value("${spring.data.redis.database:0}") int redisDatabase,
            @Value("${spring.data.redis.username:}") String redisUsername,
            @Value("${spring.data.redis.password:}") String redisPassword,
            @Value("${spring.data.redis.timeout:5000ms}") Duration redisTimeout) {
        String normalizedType = normalizeStoreType(storeType);
        if (STORE_TYPE_MEMORY.equals(normalizedType)) {
            log.warn("agentscope_state_store_memory_enabled reason=configuration");
            return new InMemoryAgentStateStore();
        }
        RedisURI redisUri = buildRedisUri(
                redisUrl,
                redisHost,
                redisPort,
                redisDatabase,
                redisUsername,
                redisPassword,
                redisTimeout);
        RedisClient redisClient = RedisClient.create(redisUri);
        log.info("agentscope_state_store_redis_enabled database={} keyPrefix={}",
                redisUri.getDatabase(), keyPrefix);
        return RedisAgentStateStore.builder()
                .lettuceClient(redisClient)
                .keyPrefix(keyPrefix)
                .build();
    }

    private String normalizeStoreType(String storeType) {
        String normalized = StringUtils.hasText(storeType)
                ? storeType.trim().toLowerCase()
                : STORE_TYPE_REDIS;
        if (STORE_TYPE_REDIS.equals(normalized) || STORE_TYPE_MEMORY.equals(normalized)) {
            return normalized;
        }
        throw new IllegalArgumentException(
                "Unsupported AgentScope state store type: " + storeType
                        + ", supported values: redis, memory");
    }

    private RedisURI buildRedisUri(
            String redisUrl,
            String redisHost,
            int redisPort,
            int redisDatabase,
            String redisUsername,
            String redisPassword,
            Duration redisTimeout) {
        RedisURI redisUri = StringUtils.hasText(redisUrl)
                ? RedisURI.create(redisUrl)
                : RedisURI.builder()
                        .withHost(redisHost)
                        .withPort(redisPort)
                        .withDatabase(redisDatabase)
                        .build();
        if (redisTimeout != null) {
            redisUri.setTimeout(redisTimeout);
        }
        if (StringUtils.hasText(redisPassword)) {
            if (StringUtils.hasText(redisUsername)) {
                redisUri.setAuthentication(redisUsername, redisPassword);
            } else {
                redisUri.setAuthentication(redisPassword);
            }
        }
        return redisUri;
    }
}
