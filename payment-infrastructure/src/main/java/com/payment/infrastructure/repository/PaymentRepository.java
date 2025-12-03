package com.payment.infrastructure.repository;

import com.payment.infrastructure.entity.PaymentEntity;
import com.payment.infrastructure.entity.PaymentEntity.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentRepository extends JpaRepository<PaymentEntity, Long> {

    Optional<PaymentEntity> findByTransactionId(String transactionId);

    List<PaymentEntity> findByStatus(PaymentStatus status);

    List<PaymentEntity> findByMerchantId(String merchantId);

    List<PaymentEntity> findByCustomerId(String customerId);

    @Query("SELECT p FROM PaymentEntity p WHERE p.status = :status AND p.createdAt < :beforeTime")
    List<PaymentEntity> findStalePayments(
            @Param("status") PaymentStatus status,
            @Param("beforeTime") LocalDateTime beforeTime);

    @Query("SELECT p FROM PaymentEntity p WHERE p.merchantId = :merchantId AND p.createdAt BETWEEN :startDate AND :endDate")
    List<PaymentEntity> findByMerchantIdAndDateRange(
            @Param("merchantId") String merchantId,
            @Param("startDate") LocalDateTime startDate,
            @Param("endDate") LocalDateTime endDate);

    @Query("SELECT p FROM PaymentEntity p WHERE p.customerId = :customerId AND p.createdAt > :since ORDER BY p.createdAt DESC")
    List<PaymentEntity> findRecentPaymentsByCustomer(
            @Param("customerId") String customerId,
            @Param("since") LocalDateTime since);

    @Query("SELECT COUNT(p) FROM PaymentEntity p WHERE p.status = :status AND p.createdAt BETWEEN :startDate AND :endDate")
    Long countByStatusAndDateRange(
            @Param("status") PaymentStatus status,
            @Param("startDate") LocalDateTime startDate,
            @Param("endDate") LocalDateTime endDate);

    @Query("SELECT p FROM PaymentEntity p WHERE p.fraudScore > :threshold AND p.status IN :statuses")
    List<PaymentEntity> findHighRiskPayments(
            @Param("threshold") Double threshold,
            @Param("statuses") List<PaymentStatus> statuses);
}
