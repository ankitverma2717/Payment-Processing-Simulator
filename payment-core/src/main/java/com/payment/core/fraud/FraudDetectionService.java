package com.payment.core.fraud;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class FraudDetectionService {

    private final RedisTemplate<String, Object> redisTemplate;

    // Fraud detection thresholds
    private static final int MAX_TRANSACTIONS_PER_MINUTE = 10;
    private static final int MAX_TRANSACTIONS_PER_HOUR = 100;
    private static final BigDecimal VELOCITY_CHECK_AMOUNT = new BigDecimal("5000.00");
    private static final BigDecimal HIGH_RISK_AMOUNT = new BigDecimal("10000.00");
    private static final double HIGH_FRAUD_SCORE_THRESHOLD = 0.7;

    public FraudDetectionService(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * Calculate fraud score for a payment transaction
     * Score ranges from 0.0 (no risk) to 1.0 (high risk)
     */
    public double calculateFraudScore(String customerId, BigDecimal amount, String country, String ipAddress) {
        double score = 0.0;

        // Check velocity (frequency of transactions)
        score += checkVelocity(customerId);

        // Check amount anomalies
        score += checkAmountAnomaly(amount);

        // Check geographic anomalies
        score += checkGeographicAnomaly(customerId, country, ipAddress);

        // Check for card testing patterns
        score += checkCardTestingPattern(customerId);

        // Normalize score to 0-1 range
        double normalizedScore = Math.min(score, 1.0);

        log.info("Fraud score calculated for customer {}: {}", customerId, normalizedScore);
        return normalizedScore;
    }

    /**
     * Check transaction velocity - rapid transactions indicate potential fraud
     */
    private double checkVelocity(String customerId) {
        String minuteKey = "fraud:velocity:minute:" + customerId;
        String hourKey = "fraud:velocity:hour:" + customerId;

        // Increment counters
        Long minuteCount = redisTemplate.opsForValue().increment(minuteKey);
        Long hourCount = redisTemplate.opsForValue().increment(hourKey);

        // Set expiry if this is the first transaction
        if (minuteCount == 1) {
            redisTemplate.expire(minuteKey, 1, TimeUnit.MINUTES);
        }
        if (hourCount == 1) {
            redisTemplate.expire(hourKey, 1, TimeUnit.HOURS);
        }

        double score = 0.0;

        // High velocity in short time window
        if (minuteCount != null && minuteCount > MAX_TRANSACTIONS_PER_MINUTE) {
            score += 0.4;
            log.warn("High velocity detected for customer {}: {} transactions per minute",
                    customerId, minuteCount);
        }

        if (hourCount != null && hourCount > MAX_TRANSACTIONS_PER_HOUR) {
            score += 0.3;
            log.warn("High velocity detected for customer {}: {} transactions per hour",
                    customerId, hourCount);
        }

        return score;
    }

    /**
     * Check for unusual transaction amounts
     */
    private double checkAmountAnomaly(BigDecimal amount) {
        double score = 0.0;

        // Very high amounts are risky
        if (amount.compareTo(HIGH_RISK_AMOUNT) > 0) {
            score += 0.3;
            log.info("High amount transaction detected: {}", amount);
        } else if (amount.compareTo(VELOCITY_CHECK_AMOUNT) > 0) {
            score += 0.1;
        }

        // Very small amounts (< $1) could indicate card testing
        if (amount.compareTo(BigDecimal.ONE) < 0) {
            score += 0.2;
            log.info("Very small amount transaction detected: {}", amount);
        }

        return score;
    }

    /**
     * Check for geographic anomalies
     */
    private double checkGeographicAnomaly(String customerId, String country, String ipAddress) {
        double score = 0.0;

        String lastCountryKey = "fraud:geo:country:" + customerId;
        String lastCountry = (String) redisTemplate.opsForValue().get(lastCountryKey);

        if (lastCountry != null && !lastCountry.equals(country)) {
            // Country changed - potential account takeover
            score += 0.3;
            log.warn("Geographic anomaly detected for customer {}: changed from {} to {}",
                    customerId, lastCountry, country);
        }

        // Store current country
        redisTemplate.opsForValue().set(lastCountryKey, country, Duration.ofHours(24));

        // Check for high-risk countries (simplified - extend with actual risk database)
        String[] highRiskCountries = { "XX", "YY" }; // Placeholder
        for (String riskCountry : highRiskCountries) {
            if (riskCountry.equals(country)) {
                score += 0.2;
                break;
            }
        }

        return score;
    }

    /**
     * Check for card testing patterns - multiple small transactions
     */
    private double checkCardTestingPattern(String customerId) {
        String key = "fraud:card-test:" + customerId;

        Long smallTransactionCount = redisTemplate.opsForValue().increment(key);

        if (smallTransactionCount == 1) {
            redisTemplate.expire(key, 5, TimeUnit.MINUTES);
        }

        if (smallTransactionCount != null && smallTransactionCount > 3) {
            log.warn("Card testing pattern detected for customer {}: {} small transactions in 5 minutes",
                    customerId, smallTransactionCount);
            return 0.5;
        }

        return 0.0;
    }

    /**
     * Check if transaction should be blocked based on fraud score
     */
    public boolean shouldBlockTransaction(double fraudScore) {
        return fraudScore >= HIGH_FRAUD_SCORE_THRESHOLD;
    }

    /**
     * Reset fraud tracking for a customer (admin function)
     */
    public void resetFraudTracking(String customerId) {
        String pattern = "fraud:*:" + customerId;
        redisTemplate.delete(redisTemplate.keys(pattern));
        log.info("Fraud tracking reset for customer: {}", customerId);
    }
}
