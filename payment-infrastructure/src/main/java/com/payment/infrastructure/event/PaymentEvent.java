package com.payment.infrastructure.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentEvent implements Serializable {

    private static final long serialVersionUID = 1L;

    private String eventId;
    private String transactionId;
    private EventType eventType;
    private BigDecimal amount;
    private String currency;
    private String merchantId;
    private String customerId;
    private String status;
    private Double fraudScore;
    private String failureReason;
    private LocalDateTime timestamp;
    private String metadata;

    public enum EventType {
        PAYMENT_INITIATED,
        PAYMENT_VALIDATED,
        PAYMENT_AUTHORIZED,
        PAYMENT_CAPTURED,
        PAYMENT_FAILED,
        PAYMENT_DECLINED,
        PAYMENT_REFUNDED,
        FRAUD_DETECTED,
        RETRY_SCHEDULED,
        RECONCILIATION_REQUIRED
    }
}
