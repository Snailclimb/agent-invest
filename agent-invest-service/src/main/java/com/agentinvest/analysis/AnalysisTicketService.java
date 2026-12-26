package com.agentinvest.analysis;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import java.time.Duration;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class AnalysisTicketService {
    private final RedisTemplate<String, Object> redisTemplate;
    // 仅限单实例且明确接受 Redis 故障降级的部署启用。
    @Value("${app.analysis.local-ticket-fallback-enabled:false}")
    private boolean localFallbackEnabled;
    private static final RedisScript<Long> CONSUME_TICKET_SCRIPT = RedisScript.of(
            "if redis.call('get', KEYS[1]) == ARGV[1] then "
                    + "return redis.call('del', KEYS[1]) else return 0 end", Long.class);
    private final Cache<String, String> localTicketStore = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(30)).maximumSize(100).build();
    public void saveTicket(String ticket, String sessionId, Duration ttl) {
        String ticketKey = "analysis:ticket:" + ticket;
        try {
            redisTemplate.opsForValue().set(ticketKey, sessionId, ttl);
        } catch (RuntimeException ex) {
            if (!localFallbackEnabled) throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "分析连接服务暂不可用，请稍后重试");
            localTicketStore.put(ticket, sessionId);
            log.warn("analysis_ticket_save_fallback_local sessionId={} message={}", sessionId, ex.getMessage(), ex);
        }
    }

    public boolean consumeTicket(String ticket, String meetingId) {
        String ticketKey = "analysis:ticket:" + ticket;
        try {
            Long consumed = redisTemplate.execute(
                    CONSUME_TICKET_SCRIPT,
                    List.of(ticketKey),
                    meetingId);
            return Long.valueOf(1L).equals(consumed)
                    || (localFallbackEnabled && localTicketStore.asMap().remove(ticket, meetingId));
        } catch (RuntimeException ex) {
            return (localFallbackEnabled && localTicketStore.asMap().remove(ticket, meetingId));
        }
    }

}
