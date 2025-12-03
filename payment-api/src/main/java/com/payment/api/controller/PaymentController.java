package com.payment.api.controller;

import com.payment.core.dto.PaymentRequest;
import com.payment.core.dto.PaymentResponse;
import com.payment.core.service.PaymentService;
import com.payment.infrastructure.entity.PaymentEntity.PaymentStatus;
import com.payment.infrastructure.repository.PaymentRepository;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentService paymentService;
    private final PaymentRepository paymentRepository;

    public PaymentController(
            PaymentService paymentService,
            PaymentRepository paymentRepository) {
        this.paymentService = paymentService;
        this.paymentRepository = paymentRepository;
    }

    @PostMapping
    public ResponseEntity<PaymentResponse> createPayment(@Valid @RequestBody PaymentRequest request) {
        log.info("Received payment request for merchant: {}, amount: {} {}",
                request.getMerchantId(), request.getAmount(), request.getCurrency());

        PaymentResponse response = paymentService.processPayment(request);

        HttpStatus status = "BLOCKED".equals(response.getStatus()) || "FAILED".equals(response.getStatus())
                ? HttpStatus.BAD_REQUEST
                : HttpStatus.CREATED;

        return ResponseEntity.status(status).body(response);
    }

    @GetMapping("/{transactionId}")
    public ResponseEntity<PaymentResponse> getPaymentStatus(@PathVariable String transactionId) {
        log.info("Fetching payment status for transaction: {}", transactionId);

        PaymentResponse response = paymentService.getPaymentStatus(transactionId);
        return ResponseEntity.ok(response);
    }

    @GetMapping
    public ResponseEntity<List<PaymentResponse>> queryPayments(
            @RequestParam(required = false) String merchantId,
            @RequestParam(required = false) String customerId,
            @RequestParam(required = false) PaymentStatus status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endDate) {

        log.info("Querying payments - merchant: {}, customer: {}, status: {}",
                merchantId, customerId, status);

        List<PaymentResponse> payments;

        if (merchantId != null && startDate != null && endDate != null) {
            payments = paymentRepository.findByMerchantIdAndDateRange(merchantId, startDate, endDate)
                    .stream()
                    .map(this::toResponse)
                    .collect(Collectors.toList());
        } else if (merchantId != null) {
            payments = paymentRepository.findByMerchantId(merchantId)
                    .stream()
                    .map(this::toResponse)
                    .collect(Collectors.toList());
        } else if (customerId != null) {
            payments = paymentRepository.findByCustomerId(customerId)
                    .stream()
                    .map(this::toResponse)
                    .collect(Collectors.toList());
        } else if (status != null) {
            payments = paymentRepository.findByStatus(status)
                    .stream()
                    .map(this::toResponse)
                    .collect(Collectors.toList());
        } else {
            payments = paymentRepository.findAll()
                    .stream()
                    .limit(100) // Limit to avoid overwhelming response
                    .map(this::toResponse)
                    .collect(Collectors.toList());
        }

        return ResponseEntity.ok(payments);
    }

    @PostMapping("/{transactionId}/refund")
    public ResponseEntity<PaymentResponse> refundPayment(@PathVariable String transactionId) {
        log.info("Processing refund for transaction: {}", transactionId);

        // Simplified refund logic
        return paymentRepository.findByTransactionId(transactionId)
                .map(payment -> {
                    if (payment.getStatus() == PaymentStatus.CAPTURED) {
                        payment.setStatus(PaymentStatus.REFUNDED);
                        paymentRepository.save(payment);

                        return ResponseEntity.ok(toResponse(payment));
                    } else {
                        PaymentResponse error = PaymentResponse.builder()
                                .transactionId(transactionId)
                                .status("ERROR")
                                .message("Payment cannot be refunded in current status: " + payment.getStatus())
                                .build();
                        return ResponseEntity.badRequest().body(error);
                    }
                })
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/health")
    public ResponseEntity<String> health() {
        return ResponseEntity.ok("Payment API is healthy");
    }

    private PaymentResponse toResponse(com.payment.infrastructure.entity.PaymentEntity payment) {
        return PaymentResponse.builder()
                .transactionId(payment.getTransactionId())
                .status(payment.getStatus().name())
                .amount(payment.getAmount())
                .currency(payment.getCurrency())
                .merchantId(payment.getMerchantId())
                .customerId(payment.getCustomerId())
                .fraudScore(payment.getFraudScore())
                .message("Payment found")
                .timestamp(payment.getCreatedAt())
                .failureReason(payment.getFailureReason())
                .build();
    }
}
