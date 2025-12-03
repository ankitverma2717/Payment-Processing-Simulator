package com.payment.api.filter;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.cas.LettuceBasedProxyManager;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.function.Supplier;

@Slf4j
@Component
public class RateLimitingFilter extends OncePerRequestFilter {

    @Value("${spring.data.redis.host:localhost}")
    private String redisHost;

    @Value("${spring.data.redis.port:6379}")
    private int redisPort;

    // Rate limits: 100 requests per minute per merchant
    private static final long CAPACITY = 100;
    private static final Duration REFILL_DURATION = Duration.ofMinutes(1);

    private ProxyManager<String> proxyManager;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        // Skip rate limiting for health check endpoints
        if (request.getRequestURI().contains("/health") ||
                request.getRequestURI().contains("/actuator")) {
            filterChain.doFilter(request, response);
            return;
        }

        // Get identifier for rate limiting (merchant ID or IP address)
        String rateLimitKey = getRateLimitKey(request);

        try {
            Bucket bucket = resolveBucket(rateLimitKey);

            if (bucket.tryConsume(1)) {
                // Request allowed
                log.debug("Rate limit check passed for key: {}", rateLimitKey);
                filterChain.doFilter(request, response);
            } else {
                // Rate limit exceeded
                log.warn("Rate limit exceeded for key: {}", rateLimitKey);
                response.setStatus(429); // Too Many Requests
                response.setContentType("application/json");
                response.getWriter().write(
                        "{\"error\":\"Rate limit exceeded\",\"message\":\"Too many requests. Please try again later.\"}");
            }
        } catch (Exception e) {
            log.error("Error in rate limiting filter", e);
            // On error, allow the request (fail open)
            filterChain.doFilter(request, response);
        }
    }

    private String getRateLimitKey(HttpServletRequest request) {
        // Try to get merchant ID from request header
        String merchantId = request.getHeader("X-Merchant-ID");

        if (merchantId != null && !merchantId.isEmpty()) {
            return "rate-limit:merchant:" + merchantId;
        }

        // Fallback to IP address
        String ipAddress = request.getRemoteAddr();
        return "rate-limit:ip:" + ipAddress;
    }

    private Bucket resolveBucket(String key) {
        if (proxyManager == null) {
            initializeProxyManager();
        }

        Supplier<BucketConfiguration> configSupplier = () -> {
            Bandwidth limit = Bandwidth.simple(CAPACITY, REFILL_DURATION);
            return BucketConfiguration.builder()
                    .addLimit(limit)
                    .build();
        };

        return proxyManager.builder().build(key, configSupplier);
    }

    private synchronized void initializeProxyManager() {
        if (proxyManager == null) {
            RedisURI redisUri = RedisURI.builder()
                    .withHost(redisHost)
                    .withPort(redisPort)
                    .build();

            RedisClient redisClient = RedisClient.create(redisUri);
            StatefulRedisConnection<String, byte[]> connection = redisClient
                    .connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE));

            proxyManager = LettuceBasedProxyManager.builderFor(connection)
                    .build();
        }
    }
}
