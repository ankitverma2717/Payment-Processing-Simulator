package com.payment.processing.producer;

import com.payment.infrastructure.event.PaymentEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.util.concurrent.CompletableFuture;

@Slf4j
@Component
public class PaymentEventProducer {

    private final KafkaTemplate<String, PaymentEvent> kafkaTemplate;

    public PaymentEventProducer(KafkaTemplate<String, PaymentEvent> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public void publishEvent(String topic, PaymentEvent event) {
        publishEvent(topic, event.getTransactionId(), event);
    }

    public void publishEvent(String topic, String key, PaymentEvent event) {
        CompletableFuture<SendResult<String, PaymentEvent>> future = kafkaTemplate.send(topic, key, event);

        future.whenComplete((result, ex) -> {
            if (ex == null) {
                log.info("Published event to topic: {} with key: {} at partition: {}, offset: {}",
                        topic, key,
                        result.getRecordMetadata().partition(),
                        result.getRecordMetadata().offset());
            } else {
                log.error("Failed to publish event to topic: {} with key: {}", topic, key, ex);
            }
        });
    }

    public void publishEventSync(String topic, PaymentEvent event) throws Exception {
        SendResult<String, PaymentEvent> result = kafkaTemplate.send(topic, event.getTransactionId(), event).get();

        log.info("Synchronously published event to topic: {} at partition: {}, offset: {}",
                topic,
                result.getRecordMetadata().partition(),
                result.getRecordMetadata().offset());
    }
}
