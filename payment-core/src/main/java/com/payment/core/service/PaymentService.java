package com.payment.core.service;

import com.payment.core.dto.PaymentRequest;
import com.payment.core.dto.PaymentResponse;
import com.payment.core.exception.PaymentProcessingException;
import com.payment.core.fraud.FraudDetectionService;
import com.payment.core.validator.PaymentValidator;
import com.payment.infrastructure.entity.PaymentEntity;
import com.payment.infrastructure.entity.PaymentEntity.PaymentStatus;
import com.payment.infrastructure.event.PaymentEvent;
import com.payment.infrastructure.repository.PaymentRepository;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

import static com.payment.infrastructure.config.KafkaConfig.Topics;

@Slf4j
@Service
public class PaymentService {

    private final PaymentRepository paymentRepository;
    private final PaymentValidator paymentValidator;
    private final FraudDetectionService fraudDetectionService;
    private final KafkaTemplate<String, PaymentEvent> kafkaTemplate;
    private final RedisTemplate<String, Object> redisTemplate;

    public PaymentService(
            PaymentRepository paymentRepository,
            PaymentValidator paymentValidator,
            FraudDetectionService fraudDetectionService,
            KafkaTemplate<String, PaymentEvent> kafkaTemplate,
            RedisTemplate<String, Object> redisTemplate) {
        this.paymentRepository = paymentRepository;
        this.paymentValidator = paymentValidator;
        this.fraudDetectionService = fraudDetectionService;
        this.kafkaTemplate = kafkaTemplate;
        this.redisTemplate = redisTemplate;
    }

    @Transactional
    @CircuitBreaker(name = "payment-service", fallbackMethod = "processPaymentFallback")
    @Retry(name = "payment-service")
    public PaymentResponse processPayment(PaymentRequest request) {
        long startTime = System.currentTimeMillis();

        try {
            // Step 1: Validate payment request
            paymentValidator.validate(request);
            log.info("Payment validation completed for merchant: {}", request.getMerchantId());

            // Step 2: Calculate fraud score
            double fraudScore = fraudDetectionService.calculateFraudScore(
                    request.getCustomerId(),
                    request.getAmount(),
                    request.getCountry(),
                    request.getIpAddress());

            // Step 3: Check if transaction should be blocked
            if (fraudDetectionService.shouldBlockTransaction(fraudScore)) {
                log.warn("Transaction blocked due to high fraud score: {} for customer: {}",
                        fraudScore, request.getCustomerId());
                return buildBlockedResponse(request, fraudScore);
            }

            // Step 4: Create payment entity
            String transactionId = generateTransactionId();
            PaymentEntity payment = buildPaymentEntity(request, transactionId, fraudScore);

            // Step 5: Persist to database
            payment = paymentRepository.save(payment);
            log.info("Payment persisted with transaction ID: {}", transactionId);

            // Step 6: Cache in Redis for quick lookups
            cachePayment(transactionId, payment);

            // Step 7: Publish event to Kafka
            publishPaymentEvent(payment, PaymentEvent.EventType.PAYMENT_INITIATED);

            long processingTime = System.currentTimeMillis() - startTime;
            log.info("Payment processed successfully in {}ms - Transaction ID: {}",
                    processingTime, transactionId);

            return buildSuccessResponse(payment);

        } catch (Exception e) {
            log.error("Error processing payment for merchant: {}", request.getMerchantId(), e);
            throw new PaymentProcessingException("Failed to process payment", e);
        }
    }

    @Cacheable(value = "payments", key = "#transactionId")
    public PaymentResponse getPaymentStatus(String transactionId) {
        log.debug("Fetching payment status for transaction: {}", transactionId);

        PaymentEntity payment = paymentRepository.findByTransactionId(transactionId)
                .orElseThrow(() -> new PaymentProcessingException("Payment not found: " + transactionId));

        return buildSuccessResponse(payment);
    }

    private String generateTransactionId() {
        return "TXN-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private PaymentEntity buildPaymentEntity(PaymentRequest request, String transactionId, double fraudScore) {
        return PaymentEntity.builder()
                .transactionId(transactionId)
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .status(PaymentStatus.INITIATED)
                .merchantId(request.getMerchantId())
                .merchantName(request.getMerchantName())
                .customerId(request.getCustomerId())
                .customerEmail(request.getCustomerEmail())
                .customerPhone(request.getCustomerPhone())
                .cardLast4(request.getCardLast4())
                .cardBrand(request.getCardBrand())
                .fraudScore(fraudScore)
                .description(request.getDescription())
                .ipAddress(request.getIpAddress())
                .userAgent(request.getUserAgent())
                .country(request.getCountry())
                .city(request.getCity())
                .createdAt(LocalDateTime.now())
                .build();
    }

    private void cachePayment(String transactionId, PaymentEntity payment) {
        try {
            redisTemplate.opsForValue().set(
                    "payment:" + transactionId,
                    payment,
                    Duration.ofMinutes(5));
            log.debug("Payment cached in Redis: {}", transactionId);
        } catch (Exception e) {
            log.warn("Failed to cache payment in Redis: {}", transactionId, e);
            // Don't fail the transaction if caching fails
        }
    }

    private void publishPaymentEvent(PaymentEntity payment, PaymentEvent.EventType eventType) {
        PaymentEvent event = PaymentEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .transactionId(payment.getTransactionId())
                .eventType(eventType)
                .amount(payment.getAmount())
                .currency(payment.getCurrency())
                .merchantId(payment.getMerchantId())
                .customerId(payment.getCustomerId())
                .status(payment.getStatus().name())
                .fraudScore(payment.getFraudScore())
                .timestamp(LocalDateTime.now())
                .build();

        String topic = getTopicForEventType(eventType);
        kafkaTemplate.send(topic, payment.getTransactionId(), event);
        log.info("Published {} event to Kafka topic: {}", eventType, topic);
    }

    private String getTopicForEventType(PaymentEvent.EventType eventType) {
        return switch (eventType) {
            case PAYMENT_INITIATED -> Topics.PAYMENT_INITIATED;
            case PAYMENT_VALIDATED -> Topics.PAYMENT_VALIDATED;
            case PAYMENT_AUTHORIZED -> Topics.PAYMENT_AUTHORIZED;
            case PAYMENT_CAPTURED -> Topics.PAYMENT_CAPTURED;
            case PAYMENT_FAILED -> Topics.PAYMENT_FAILED;
            case FRAUD_DETECTED -> Topics.FRAUD_DETECTED;
            default -> Topics.PAYMENT_INITIATED;
        };
    }

    private PaymentResponse buildSuccessResponse(PaymentEntity payment) {
        return PaymentResponse.builder()
                .transactionId(payment.getTransactionId())
                .status(payment.getStatus().name())
                .amount(payment.getAmount())
                .currency(payment.getCurrency())
                .merchantId(payment.getMerchantId())
                .customerId(payment.getCustomerId())
                .fraudScore(payment.getFraudScore())
                .message("Payment initiated successfully")
                .timestamp(payment.getCreatedAt())
                .build();
    }

    private PaymentResponse buildBlockedResponse(PaymentRequest request, double fraudScore) {
        return PaymentResponse.builder()
                .status("BLOCKED")
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .merchantId(request.getMerchantId())
                .customerId(request.getCustomerId())
                .fraudScore(fraudScore)
                .message("Transaction blocked due to fraud detection")
                .failureReason("High fraud risk score: " + fraudScore)
                .timestamp(LocalDateTime.now())
                .build();
    }

    // Fallback method for circuit breaker
    private PaymentResponse processPaymentFallback(PaymentRequest request, Exception e) {
        log.error("Circuit breaker activated for payment processing", e);
        return PaymentResponse.builder()
                .status("FAILED")
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .merchantId(request.getMerchantId())
                .customerId(request.getCustomerId())
                .fraudScore(0.0)
                .message("Payment processing temporarily unavailable")
                .failureReason("System overload - please try again")
                .timestamp(LocalDateTime.now())
                .build();
    }
}
