package com.payment.processing.consumer;

import com.payment.infrastructure.entity.PaymentEntity;
import com.payment.infrastructure.entity.PaymentEntity.PaymentStatus;
import com.payment.infrastructure.event.PaymentEvent;
import com.payment.infrastructure.repository.PaymentRepository;
import com.payment.processing.service.PaymentProcessingService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

import static com.payment.infrastructure.config.KafkaConfig.Topics;

@Slf4j
@Component
public class PaymentEventConsumer {

    private final PaymentProcessingService processingService;
    private final PaymentRepository paymentRepository;

    public PaymentEventConsumer(
            PaymentProcessingService processingService,
            PaymentRepository paymentRepository) {
        this.processingService = processingService;
        this.paymentRepository = paymentRepository;
    }

    @KafkaListener(topics = Topics.PAYMENT_INITIATED, groupId = "${spring.kafka.consumer.group-id}", containerFactory = "kafkaListenerContainerFactory")
    public void handlePaymentInitiated(
            @Payload PaymentEvent event,
            @Header(KafkaHeaders.RECEIVED_PARTITION) int partition,
            Acknowledgment acknowledgment) {

        long startTime = System.currentTimeMillis();
        log.info("Received PAYMENT_INITIATED event: {} from partition: {}",
                event.getTransactionId(), partition);

        try {
            // Check for duplicate processing (idempotency)
            if (isAlreadyProcessed(event.getTransactionId(), PaymentStatus.PROCESSING)) {
                log.warn("Event already processed: {}", event.getTransactionId());
                acknowledgment.acknowledge();
                return;
            }

            // Process the payment authorization
            processingService.authorizePayment(event);

            // Manually commit the offset
            acknowledgment.acknowledge();

            long processingTime = System.currentTimeMillis() - startTime;
            log.info("PAYMENT_INITIATED processed in {}ms - Transaction: {}",
                    processingTime, event.getTransactionId());

        } catch (Exception e) {
            log.error("Error processing PAYMENT_INITIATED event: {}", event.getTransactionId(), e);
            // Don't acknowledge - message will be retried
            // After max retries, it will go to DLQ
        }
    }

    @KafkaListener(topics = Topics.PAYMENT_AUTHORIZED, groupId = "${spring.kafka.consumer.group-id}", containerFactory = "kafkaListenerContainerFactory")
    public void handlePaymentAuthorized(
            @Payload PaymentEvent event,
            Acknowledgment acknowledgment) {

        log.info("Received PAYMENT_AUTHORIZED event: {}", event.getTransactionId());

        try {
            if (isAlreadyProcessed(event.getTransactionId(), PaymentStatus.CAPTURED)) {
                log.warn("Event already processed: {}", event.getTransactionId());
                acknowledgment.acknowledge();
                return;
            }

            // Capture the payment
            processingService.capturePayment(event);
            acknowledgment.acknowledge();

        } catch (Exception e) {
            log.error("Error processing PAYMENT_AUTHORIZED event: {}", event.getTransactionId(), e);
        }
    }

    @KafkaListener(topics = Topics.PAYMENT_FAILED, groupId = "${spring.kafka.consumer.group-id}", containerFactory = "kafkaListenerContainerFactory")
    public void handlePaymentFailed(
            @Payload PaymentEvent event,
            Acknowledgment acknowledgment) {

        log.info("Received PAYMENT_FAILED event: {}", event.getTransactionId());

        try {
            // Handle failed payment - could trigger retry logic
            processingService.handleFailedPayment(event);
            acknowledgment.acknowledge();

        } catch (Exception e) {
            log.error("Error processing PAYMENT_FAILED event: {}", event.getTransactionId(), e);
        }
    }

    @KafkaListener(topics = Topics.FRAUD_DETECTED, groupId = "${spring.kafka.consumer.group-id}", containerFactory = "kafkaListenerContainerFactory")
    public void handleFraudDetected(
            @Payload PaymentEvent event,
            Acknowledgment acknowledgment) {

        log.warn("Received FRAUD_DETECTED event: {} with score: {}",
                event.getTransactionId(), event.getFraudScore());

        try {
            // Handle fraud - block payment, alert security team
            processingService.handleFraudDetected(event);
            acknowledgment.acknowledge();

        } catch (Exception e) {
            log.error("Error processing FRAUD_DETECTED event: {}", event.getTransactionId(), e);
        }
    }

    /**
     * Check if event has already been processed (idempotency check)
     */
    private boolean isAlreadyProcessed(String transactionId, PaymentStatus minStatus) {
        return paymentRepository.findByTransactionId(transactionId)
                .map(payment -> payment.getStatus().ordinal() >= minStatus.ordinal())
                .orElse(false);
    }
}
