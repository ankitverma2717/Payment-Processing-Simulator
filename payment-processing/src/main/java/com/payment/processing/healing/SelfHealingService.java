package com.payment.processing.healing;

import com.payment.infrastructure.entity.PaymentEntity;
import com.payment.infrastructure.entity.PaymentEntity.PaymentStatus;
import com.payment.infrastructure.event.PaymentEvent;
import com.payment.infrastructure.repository.PaymentRepository;
import com.payment.processing.producer.PaymentEventProducer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static com.payment.infrastructure.config.KafkaConfig.Topics;

@Slf4j
@Service
public class SelfHealingService {

    private final PaymentRepository paymentRepository;
    private final PaymentEventProducer eventProducer;

    // Configuration
    private static final int STALE_PAYMENT_MINUTES = 15;
    private static final int MAX_RETRY_ATTEMPTS = 3;

    public SelfHealingService(
            PaymentRepository paymentRepository,
            PaymentEventProducer eventProducer) {
        this.paymentRepository = paymentRepository;
        this.eventProducer = eventProducer;
    }

    /**
     * Scheduled job to find and recover stale payments
     * Runs every 5 minutes
     */
    @Scheduled(fixedRate = 300000) // 5 minutes
    @Transactional
    public void recoverStalePayments() {
        log.info("Starting stale payment recovery job");

        LocalDateTime staleThreshold = LocalDateTime.now().minusMinutes(STALE_PAYMENT_MINUTES);

        // Find payments stuck in INITIATED state
        List<PaymentEntity> staleInitiated = paymentRepository.findStalePayments(
                PaymentStatus.INITIATED, staleThreshold);

        staleInitiated.forEach(this::retryInitiatedPayment);

        // Find payments stuck in PROCESSING state
        List<PaymentEntity> staleProcessing = paymentRepository.findStalePayments(
                PaymentStatus.PROCESSING, staleThreshold);

        staleProcessing.forEach(this::retryProcessingPayment);

        // Find payments stuck in AUTHORIZED state
        List<PaymentEntity> staleAuthorized = paymentRepository.findStalePayments(
                PaymentStatus.AUTHORIZED, staleThreshold);

        staleAuthorized.forEach(this::retryAuthorizedPayment);

        log.info("Stale payment recovery completed: {} initiated, {} processing, {} authorized",
                staleInitiated.size(), staleProcessing.size(), staleAuthorized.size());
    }

    /**
     * Retry payment stuck in INITIATED state
     */
    private void retryInitiatedPayment(PaymentEntity payment) {
        log.warn("Recovering stale INITIATED payment: {}", payment.getTransactionId());

        try {
            // Re-publish the initiated event to trigger processing
            PaymentEvent event = buildPaymentEvent(payment, PaymentEvent.EventType.PAYMENT_INITIATED);
            eventProducer.publishEvent(Topics.PAYMENT_INITIATED, event);

            log.info("Re-published INITIATED event for recovery: {}", payment.getTransactionId());
        } catch (Exception e) {
            log.error("Failed to recover stale payment: {}", payment.getTransactionId(), e);
            markPaymentAsFailed(payment, "Recovery failed after timeout");
        }
    }

    /**
     * Retry payment stuck in PROCESSING state
     */
    private void retryProcessingPayment(PaymentEntity payment) {
        log.warn("Recovering stale PROCESSING payment: {}", payment.getTransactionId());

        try {
            // Move back to INITIATED and retry
            payment.setStatus(PaymentStatus.INITIATED);
            paymentRepository.save(payment);

            PaymentEvent event = buildPaymentEvent(payment, PaymentEvent.EventType.PAYMENT_INITIATED);
            eventProducer.publishEvent(Topics.PAYMENT_INITIATED, event);

            log.info("Reset PROCESSING payment to INITIATED for recovery: {}",
                    payment.getTransactionId());
        } catch (Exception e) {
            log.error("Failed to recover stale processing payment: {}",
                    payment.getTransactionId(), e);
            markPaymentAsFailed(payment, "Processing timeout - recovery failed");
        }
    }

    /**
     * Retry payment stuck in AUTHORIZED state
     */
    private void retryAuthorizedPayment(PaymentEntity payment) {
        log.warn("Recovering stale AUTHORIZED payment: {}", payment.getTransactionId());

        try {
            // Re-publish authorized event to trigger capture
            PaymentEvent event = buildPaymentEvent(payment, PaymentEvent.EventType.PAYMENT_AUTHORIZED);
            eventProducer.publishEvent(Topics.PAYMENT_AUTHORIZED, event);

            log.info("Re-published AUTHORIZED event for recovery: {}",
                    payment.getTransactionId());
        } catch (Exception e) {
            log.error("Failed to recover stale authorized payment: {}",
                    payment.getTransactionId(), e);
            markPaymentAsFailed(payment, "Capture timeout - recovery failed");
        }
    }

    /**
     * Reconciliation job to detect orphaned transactions
     * Runs every 30 minutes
     */
    @Scheduled(fixedRate = 1800000) // 30 minutes
    @Transactional
    public void reconcileOrphanedTransactions() {
        log.info("Starting orphaned transaction reconciliation");

        LocalDateTime reconciliationThreshold = LocalDateTime.now().minusHours(1);

        // Find all non-terminal states older than threshold
        List<PaymentStatus> nonTerminalStates = List.of(
                PaymentStatus.INITIATED,
                PaymentStatus.PENDING,
                PaymentStatus.PROCESSING,
                PaymentStatus.AUTHORIZED);

        for (PaymentStatus status : nonTerminalStates) {
            List<PaymentEntity> orphanedPayments = paymentRepository.findStalePayments(status, reconciliationThreshold);

            orphanedPayments.forEach(payment -> {
                log.warn("Orphaned transaction detected: {} in status: {}",
                        payment.getTransactionId(), status);

                // Publish reconciliation event
                PaymentEvent event = buildPaymentEvent(
                        payment, PaymentEvent.EventType.RECONCILIATION_REQUIRED);
                eventProducer.publishEvent(Topics.RECONCILIATION, event);
            });

            log.info("Found {} orphaned payments in {} status",
                    orphanedPayments.size(), status);
        }
    }

    /**
     * Exponential backoff retry for failed payments
     */
    @Transactional
    public void retryFailedPayment(String transactionId, int attemptNumber) {
        if (attemptNumber > MAX_RETRY_ATTEMPTS) {
            log.error("Max retry attempts reached for payment: {}", transactionId);
            return;
        }

        PaymentEntity payment = paymentRepository.findByTransactionId(transactionId)
                .orElse(null);

        if (payment == null) {
            log.error("Payment not found for retry: {}", transactionId);
            return;
        }

        // Calculate exponential backoff delay
        long delayMillis = calculateBackoffDelay(attemptNumber);

        log.info("Scheduling retry #{} for payment: {} with delay: {}ms",
                attemptNumber, transactionId, delayMillis);

        try {
            // Simulate delay (in production, use scheduled executor)
            Thread.sleep(delayMillis);

            // Reset status and retry
            payment.setStatus(PaymentStatus.INITIATED);
            paymentRepository.save(payment);

            PaymentEvent event = buildPaymentEvent(payment, PaymentEvent.EventType.RETRY_SCHEDULED);
            eventProducer.publishEvent(Topics.PAYMENT_INITIATED, event);

            log.info("Retry #{} initiated for payment: {}", attemptNumber, transactionId);

        } catch (Exception e) {
            log.error("Failed to execute retry #{} for payment: {}",
                    attemptNumber, transactionId, e);
        }
    }

    /**
     * Calculate exponential backoff delay
     * Delay = base * (2 ^ attempt) with jitter
     */
    private long calculateBackoffDelay(int attemptNumber) {
        long baseDelay = 1000; // 1 second
        long exponentialDelay = baseDelay * (long) Math.pow(2, attemptNumber - 1);

        // Add jitter (±20%)
        long jitter = (long) (exponentialDelay * 0.2 * Math.random());

        return exponentialDelay + jitter;
    }

    private void markPaymentAsFailed(PaymentEntity payment, String reason) {
        payment.setStatus(PaymentStatus.FAILED);
        payment.setFailureReason(reason);
        paymentRepository.save(payment);

        PaymentEvent failedEvent = buildPaymentEvent(payment, PaymentEvent.EventType.PAYMENT_FAILED);
        failedEvent.setFailureReason(reason);
        eventProducer.publishEvent(Topics.PAYMENT_FAILED, failedEvent);
    }

    private PaymentEvent buildPaymentEvent(PaymentEntity payment, PaymentEvent.EventType eventType) {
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
}
