package com.agentinvest.market.access;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.util.List;

/** 行情 HTTP 入口的用户读取额度，与内部工具调用和付费分析额度分开。 */
@Service
public class MarketReadAdmissionService {
    // 首个请求开启 60 秒固定窗口；拒绝请求不扣额度、不延长窗口。
    static final RedisScript<Long> ADMIT_SCRIPT = RedisScript.of("""
            local raw = redis.call('GET', KEYS[1])
            if not raw then
              redis.call('SET', KEYS[1], '1', 'EX', 60)
              return 1
            end
            local count = tonumber(raw)
            if not count or count < 1 or count ~= math.floor(count)
                or redis.call('PTTL', KEYS[1]) < 0 then return -1 end
            if count >= tonumber(ARGV[1]) then return 2 end
            redis.call('INCR', KEYS[1])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final MeterRegistry metrics;
    private final int limit;

    public MarketReadAdmissionService(StringRedisTemplate redis, MeterRegistry metrics,
            @Value("${app.market-access.requests-per-minute:240}") int limit) {
        if (limit <= 0) throw new IllegalArgumentException("行情读取额度必须大于 0");
        this.redis = redis;
        this.metrics = metrics;
        this.limit = limit;
    }

    public void admit(Long userId) {
        if (userId == null || userId <= 0) throw new BusinessException(ResultCode.UNAUTHORIZED);
        Long result;
        try {
            result = redis.execute(ADMIT_SCRIPT, List.of("market:access:user:" + userId), Integer.toString(limit));
        } catch (RuntimeException ex) {
            unavailable();
            return;
        }
        if (Long.valueOf(1).equals(result)) {
            record("accepted");
        } else if (Long.valueOf(2).equals(result)) {
            record("limited");
            throw new BusinessException(ResultCode.TOO_MANY_REQUESTS, "行情请求过于频繁，请稍后重试");
        } else {
            unavailable();
        }
    }

    private void unavailable() {
        record("unavailable");
        throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "行情访问额度服务暂不可用，请稍后重试");
    }

    private void record(String outcome) {
        metrics.counter("agentinvest.market.admission", "outcome", outcome).increment();
    }
}
