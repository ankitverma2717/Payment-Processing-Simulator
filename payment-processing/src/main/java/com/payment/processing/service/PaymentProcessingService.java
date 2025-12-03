package com.payment.processing.service;

import com.payment.infrastructure.entity.PaymentEntity;
import com.payment.infrastructure.entity.PaymentEntity.PaymentStatus;
import com.payment.infrastructure.event.PaymentEvent;
import com.payment.infrastructure.repository.PaymentRepository;
import com.payment.processing.producer.PaymentEventProducer;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Random;

import static com.payment.infrastructure.config.KafkaConfig.Topics;

@Slf4j
@Service
public class PaymentProcessingService {

    private final PaymentRepository paymentRepository;
    private final PaymentEventProducer eventProducer;
    private final Random random = new Random();

    public PaymentProcessingService(
            PaymentRepository paymentRepository,
            PaymentEventProducer eventProducer) {
        this.paymentRepository = paymentRepository;
        this.eventProducer = eventProducer;
    }

    @Transactional
    @CircuitBreaker(name = "payment-processing", fallbackMethod = "authorizePaymentFallback")
    @Retry(name = "payment-processing")
    public void authorizePayment(PaymentEvent event) {
        log.info("Authorizing payment: {}", event.getTransactionId());

        PaymentEntity payment = getPayment(event.getTransactionId());

        // Simulate authorization processing with external gateway
        boolean authorized = simulateGatewayAuthorization(payment);

        if (authorized) {
            payment.setStatus(PaymentStatus.AUTHORIZED);
            payment.setProcessedAt(LocalDateTime.now());
            paymentRepository.save(payment);

            // Publish authorized event
            PaymentEvent authorizedEvent = buildEvent(payment, PaymentEvent.EventType.PAYMENT_AUTHORIZED);
            eventProducer.publishEvent(Topics.PAYMENT_AUTHORIZED, authorizedEvent);

            log.info("Payment authorized successfully: {}", event.getTransactionId());
        } else {
            handleAuthorizationFailure(payment, "Gateway declined transaction");
        }
    }

    @Transactional
    @CircuitBreaker(name = "payment-processing")
    @Retry(name = "payment-processing")
    public void capturePayment(PaymentEvent event) {
        log.info("Capturing payment: {}", event.getTransactionId());

        PaymentEntity payment = getPayment(event.getTransactionId());

        // Simulate capture processing
        boolean captured = simulateGatewayCapture(payment);

        if (captured) {
            payment.setStatus(PaymentStatus.CAPTURED);
            payment.setProcessedAt(LocalDateTime.now());
            paymentRepository.save(payment);

            // Publish captured event
            PaymentEvent capturedEvent = buildEvent(payment, PaymentEvent.EventType.PAYMENT_CAPTURED);
            eventProducer.publishEvent(Topics.PAYMENT_CAPTURED, capturedEvent);

            log.info("Payment captured successfully: {}", event.getTransactionId());
        } else {
            handleCaptureFailure(payment, "Gateway failed to capture funds");
        }
    }

    @Transactional
    public void handleFailedPayment(PaymentEvent event) {
        log.warn("Handling failed payment: {}", event.getTransactionId());

        PaymentEntity payment = getPayment(event.getTransactionId());

        payment.setStatus(PaymentStatus.FAILED);
        payment.setFailureReason(event.getFailureReason());
        paymentRepository.save(payment);

        // Could implement retry logic here based on failure reason
        // For now, just log the failure
        log.info("Payment marked as FAILED: {} - Reason: {}",
                event.getTransactionId(), event.getFailureReason());
    }

    @Transactional
    public void handleFraudDetected(PaymentEvent event) {
        log.warn("Handling fraud detection for payment: {} with score: {}",
                event.getTransactionId(), event.getFraudScore());

        PaymentEntity payment = getPayment(event.getTransactionId());

        payment.setStatus(PaymentStatus.DECLINED);
        payment.setFailureReason("Fraud detected - Score: " + event.getFraudScore());
        paymentRepository.save(payment);

        // Additional fraud handling - alert security team, block customer, etc.
        log.info("Payment declined due to fraud: {} - Score: {}",
                event.getTransactionId(), event.getFraudScore());
    }

    /**
     * Simulate payment gateway authorization
     * In production, this would call actual payment gateway APIs
     */
    private boolean simulateGatewayAuthorization(PaymentEntity payment) {
        try {
            // Simulate network delay
            Thread.sleep(random.nextInt(50) + 10); // 10-60ms delay

            // 95% success rate for simulation
            return random.nextDouble() < 0.95;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * Simulate payment gateway capture
     */
    private boolean simulateGatewayCapture(PaymentEntity payment) {
        try {
            Thread.sleep(random.nextInt(30) + 10); // 10-40ms delay

            // 98% success rate for capture (higher than auth)
            return random.nextDouble() < 0.98;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void handleAuthorizationFailure(PaymentEntity payment, String reason) {
        payment.setStatus(PaymentStatus.DECLINED);
        payment.setFailureReason(reason);
        paymentRepository.save(payment);

        PaymentEvent failedEvent = buildEvent(payment, PaymentEvent.EventType.PAYMENT_FAILED);
        failedEvent.setFailureReason(reason);
        eventProducer.publishEvent(Topics.PAYMENT_FAILED, failedEvent);

        log.warn("Payment authorization failed: {} - Reason: {}",
                payment.getTransactionId(), reason);
    }

    private void handleCaptureFailure(PaymentEntity payment, String reason) {
        payment.setStatus(PaymentStatus.FAILED);
        payment.setFailureReason(reason);
        paymentRepository.save(payment);

        PaymentEvent failedEvent = buildEvent(payment, PaymentEvent.EventType.PAYMENT_FAILED);
        failedEvent.setFailureReason(reason);
        eventProducer.publishEvent(Topics.PAYMENT_FAILED, failedEvent);

        log.warn("Payment capture failed: {} - Reason: {}",
                payment.getTransactionId(), reason);
    }

    private PaymentEntity getPayment(String transactionId) {
        return paymentRepository.findByTransactionId(transactionId)
                .orElseThrow(() -> new RuntimeException("Payment not found: " + transactionId));
    }

    private PaymentEvent buildEvent(PaymentEntity payment, PaymentEvent.EventType eventType) {
        return PaymentEvent.builder()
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
    }

    // Fallback method for circuit breaker
    private void authorizePaymentFallback(PaymentEvent event, Exception e) {
        log.error("Circuit breaker activated for payment authorization: {}",
                event.getTransactionId(), e);

        PaymentEntity payment = getPayment(event.getTransactionId());
        handleAuthorizationFailure(payment, "Service temporarily unavailable");
    }
}
