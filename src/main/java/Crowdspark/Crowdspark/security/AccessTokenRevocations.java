package Crowdspark.Crowdspark.security;

import Crowdspark.Crowdspark.queue.RedisOutageLog;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/**
 * Access tokens are stateless, so "sign out everywhere" also records that moment in
 * Redis, and older tokens are refused until they would have expired anyway.
 * If Redis is down the account status check in JwtAuthenticationFilter still applies.
 */
@Component
public class AccessTokenRevocations {

    private final StringRedisTemplate redis;
    private final Duration keepFor;

    public AccessTokenRevocations(StringRedisTemplate redis,
                                  @Value("${jwt.access.expiration}") long accessTokenMillis) {
        this.redis = redis;
        this.keepFor = Duration.ofMillis(accessTokenMillis);
    }

    public void signedOutNow(Long userId) {
        try {
            redis.opsForValue().set(key(userId), Long.toString(Instant.now().getEpochSecond()), keepFor);
        } catch (Exception e) {
            RedisOutageLog.failure("recording a sign-out", e);
        }
    }

    public boolean isRevoked(Long userId, Date issuedAt) {
        if (issuedAt == null) return false;
        try {
            String signedOutAt = redis.opsForValue().get(key(userId));
            return signedOutAt != null && issuedAt.toInstant().getEpochSecond() < Long.parseLong(signedOutAt);
        } catch (Exception e) {
            RedisOutageLog.failure("checking a sign-out", e);
            return false;
        }
    }

    private static String key(Long userId) {
        return "auth:signed-out:" + userId;
    }
}
