package com.agentinvest.analysis;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 用户付费分析入口共享的次数准入。额度不是 token 或金额预算；准入后失败不退还次数。
 */
@Slf4j
@Service
public class AnalysisAdmissionService {

    // 同时读取、检查、扣减并设置 TTL，避免并发超额与 INCR/EXPIRE 之间失败。
    static final RedisScript<Long> ADMIT_SCRIPT = RedisScript.of("""
            local minute = tonumber(redis.call('GET', KEYS[1]) or '0')
            local day = tonumber(redis.call('GET', KEYS[2]) or '0')
            if not minute or not day or minute < 0 or day < 0
                or minute ~= math.floor(minute) or day ~= math.floor(day) then
              return -1
            end
            if minute >= tonumber(ARGV[1]) then return 2 end
            if day >= tonumber(ARGV[2]) then return 3 end
            redis.call('INCR', KEYS[1])
            redis.call('EXPIRE', KEYS[1], 70)
            redis.call('INCR', KEYS[2])
            redis.call('EXPIRE', KEYS[2], 93600)
            return 1
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final MeterRegistry meterRegistry;
    private final int rateLimitPerMinute;
    private final int dailyBudgetMaxCalls;

    public AnalysisAdmissionService(
            StringRedisTemplate redisTemplate,
            MeterRegistry meterRegistry,
            @Value("${app.analysis.rate-limit-per-minute:10}") int rateLimitPerMinute,
            @Value("${app.analysis.daily-budget-max-calls:200}") int dailyBudgetMaxCalls) {
        if (rateLimitPerMinute <= 0 || dailyBudgetMaxCalls <= 0) {
            throw new IllegalArgumentException("分析次数上限必须大于 0");
        }
        this.redisTemplate = redisTemplate;
        this.meterRegistry = meterRegistry;
        this.rateLimitPerMinute = rateLimitPerMinute;
        this.dailyBudgetMaxCalls = dailyBudgetMaxCalls;
    }

    public void admit(Long userId) {
        if (userId == null || userId <= 0) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        LocalDateTime now = LocalDateTime.now();
        // 沿用原有计数 key，部署新版本不会重置当日已使用次数。所有实例须使用相同时区。
        List<String> keys = List.of(
                "analysis:ratelimit:" + userId + ":" + now.format(DateTimeFormatter.ofPattern("yyyyMMddHHmm")),
                "analysis:budget:daily:" + userId + ":" + now.format(DateTimeFormatter.BASIC_ISO_DATE));
        Long result;
        try {
            result = redisTemplate.execute(ADMIT_SCRIPT, keys,
                    Integer.toString(rateLimitPerMinute), Integer.toString(dailyBudgetMaxCalls));
        } catch (RuntimeException ex) {
            log.warn("analysis_admission_unavailable userId={} message={}", userId, ex.getMessage());
            record("unavailable");
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "分析额度服务暂不可用，请稍后重试");
        }
        if (Long.valueOf(1).equals(result)) {
            record("accepted");
            return;
        }
        if (Long.valueOf(2).equals(result)) {
            record("minute_limit");
            throw new BusinessException(ResultCode.TOO_MANY_REQUESTS, "请求过于频繁，请稍后再试");
        }
        if (Long.valueOf(3).equals(result)) {
            record("daily_limit");
            throw new BusinessException(ResultCode.TOO_MANY_REQUESTS, "已达到今日分析次数上限");
        }
        record("unavailable");
        throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "分析额度服务暂不可用，请稍后重试");
    }

    private void record(String outcome) {
        meterRegistry.counter("agentinvest.analysis.admission", "outcome", outcome).increment();
    }
}
