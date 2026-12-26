package com.agentinvest.alert;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** Atomically advances a stock's baseline and returns the preceding sample to the scan owner. */
@Slf4j
@Component
public class AlertBaselineStore {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final RedisScript<String> EXCHANGE = RedisScript.of("""
            local previous = redis.call('HMGET', KEYS[1], 'scan', 'day', 'quote', 'value')
            local quote = ARGV[3]
            if ARGV[5] == 'optional' and quote == '0' then quote = previous[3] or '0' end
            if previous[1] and (tonumber(ARGV[1]) < tonumber(previous[1])
                or tonumber(ARGV[2]) < tonumber(previous[2])
                or tonumber(quote) < tonumber(previous[3])) then
              return 'out_of_order'
            end
            redis.call('HSET', KEYS[1], 'scan', ARGV[1], 'day', ARGV[2], 'quote', quote, 'value', ARGV[4])
            redis.call('EXPIRE', KEYS[1], 604800)
            return previous[4] or ''
            """, String.class);

    private final StringRedisTemplate redis;

    public AlertBaselineStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public record Sample<T>(boolean accepted, T previous) {}

    public Sample<BigDecimal> price(String code, long scanTime, long quoteTime, BigDecimal value) {
        return exchange("price:" + code, scanTime, 0, quoteTime, value, BigDecimal.class, false);
    }

    public Sample<IndicatorSnapshot> indicators(String code, long scanTime, LocalDate barDate,
            long quoteTime, IndicatorSnapshot value) {
        return exchange("indicators:" + code, scanTime, barDate == null ? 0 : barDate.toEpochDay(),
                quoteTime, value, IndicatorSnapshot.class, true);
    }

    private <T> Sample<T> exchange(String suffix, long scanTime, long barDay, long quoteTime, T value,
            Class<T> type, boolean optionalQuote) {
        try {
            String previous = redis.execute(EXCHANGE, List.of("market:alert:baseline:v1:" + suffix),
                    Long.toString(scanTime), Long.toString(barDay), Long.toString(quoteTime),
                    JSON.writeValueAsString(value), optionalQuote ? "optional" : "required");
            if (previous == null) throw new IllegalStateException("预警快照更新未返回结果");
            if ("out_of_order".equals(previous)) return new Sample<>(false, null);
            return new Sample<>(true, previous.isEmpty() ? null : JSON.readValue(previous, type));
        } catch (DataAccessException ex) {
            // Threshold rules only need the current value. Crossings require a confirmed prior sample.
            log.warn("alert_baseline_unavailable key={} errorType={}", suffix, ex.getClass().getSimpleName());
            return new Sample<>(true, null);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("预警快照序列化失败", ex);
        }
    }
}
