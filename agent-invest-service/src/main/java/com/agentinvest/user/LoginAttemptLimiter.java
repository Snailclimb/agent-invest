package com.agentinvest.user;

import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;

/** 每个账号 15 分钟最多 10 次尝试；INCR 和过期原子设置，成功登录清除计数。 */
@Component
@RequiredArgsConstructor
public class LoginAttemptLimiter {
    private final StringRedisTemplate redis;
    private static final RedisScript<Long> ATTEMPT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then redis.call('EXPIRE', KEYS[1], 900) end
            return count
            """, Long.class);
    private String key(String username) {
        return "auth:login-attempt:" + DigestUtils.md5DigestAsHex(
                username.trim().toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.UTF_8));
    }
    public void check(String username) {
        Long attempts;
        try { attempts = redis.execute(ATTEMPT, List.of(key(username))); }
        catch (RuntimeException ex) {
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "登录服务暂不可用，请稍后重试");
        }
        if (attempts == null) throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE);
        if (attempts > 10) throw new BusinessException(ResultCode.TOO_MANY_REQUESTS, "登录尝试过于频繁，请 15 分钟后重试");
    }
    public void clear(String username) { redis.delete(key(username)); }
}
