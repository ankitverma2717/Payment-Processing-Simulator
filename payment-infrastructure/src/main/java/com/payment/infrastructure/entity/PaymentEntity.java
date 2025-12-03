package com.payment.infrastructure.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "payments", indexes = {
        @Index(name = "idx_transaction_id", columnList = "transactionId", unique = true),
        @Index(name = "idx_status", columnList = "status"),
        @Index(name = "idx_merchant_id", columnList = "merchantId"),
        @Index(name = "idx_created_at", columnList = "createdAt")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 100)
    private String transactionId;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PaymentStatus status;

    @Column(nullable = false, length = 100)
    private String merchantId;

    @Column(nullable = false, length = 100)
    private String merchantName;

    @Column(nullable = false, length = 100)
    private String customerId;

    @Column(length = 200)
    private String customerEmail;

    @Column(length = 50)
    private String customerPhone;

    @Column(length = 100)
    private String cardLast4;

    @Column(length = 20)
    private String cardBrand;

    @Column(nullable = false)
    private Double fraudScore;

    @Column(length = 500)
    private String description;

    @Column(length = 100)
    private String ipAddress;

    @Column(length = 100)
    private String userAgent;

    @Column(length = 50)
    private String country;

    @Column(length = 100)
    private String city;

    @Column(length = 1000)
    private String failureReason;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column
    private LocalDateTime processedAt;

    @Column
    private LocalDateTime updatedAt;

    @Version
    private Long version;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (fraudScore == null) {
            fraudScore = 0.0;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public enum PaymentStatus {
        INITIATED,
        PENDING,
        PROCESSING,
        AUTHORIZED,
        CAPTURED,
        FAILED,
        DECLINED,
        REFUNDED,
        PARTIALLY_REFUNDED,
        CANCELLED
    }
}
