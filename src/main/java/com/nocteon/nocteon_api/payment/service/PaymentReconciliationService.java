package com.nocteon.nocteon_api.payment.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import com.nocteon.nocteon_api.monitoring.enums.AlertSeverity;
import com.nocteon.nocteon_api.monitoring.enums.AlertType;
import com.nocteon.nocteon_api.monitoring.metrics.PaymentMetrics;
import com.nocteon.nocteon_api.monitoring.service.AlertService;
import com.nocteon.nocteon_api.payment.dto.request.PaymobTransactionObj;
import com.nocteon.nocteon_api.payment.dto.response.PaymentReconciliationReport;
import com.nocteon.nocteon_api.payment.entity.Payment;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.payment.enums.PaymentWebhookResult;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Paymob transaction-inquiry reconciliation for stale PENDING payments.
 *
 * <p>A webhook can be lost while the payment succeeded at Paymob. This job
 * asks Paymob for the latest transaction of every old PENDING payment and
 * applies it through the same processTransaction path (order lock, history,
 * idempotency, alerts). Gateway inquiries happen outside a transaction so a
 * slow provider never holds a DB connection or row lock.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentReconciliationService {

    private final PaymentRepository paymentRepository;
    private final PaymentService paymentService;
    private final PaymentMetrics paymentMetrics;
    private final AlertService alertService;

    @Value("${application.paymob.reconcile-grace-minutes:10}")
    private long graceMinutes;

    @Value("${application.paymob.reconcile-batch-size:25}")
    private int batchSize;

    public PaymentReconciliationReport reconcilePendingPayments() {
        Instant startedAt = Instant.now();
        int safeBatch = Math.min(Math.max(batchSize, 1), 200);
        Instant cutoff = startedAt.minus(Math.max(graceMinutes, 0), ChronoUnit.MINUTES);
        List<Payment> candidates = paymentRepository.findStalePendingPaymentsForReconciliation(
                PaymentStatus.PENDING, cutoff, PageRequest.of(0, safeBatch));

        int checked = 0;
        int paid = 0;
        int declined = 0;
        int pending = 0;
        int lateCaptured = 0;
        int notFound = 0;
        int duplicate = 0;
        int ignored = 0;
        int errors = 0;

        for (Payment payment : candidates) {
            checked++;
            try {
                Optional<PaymobTransactionObj> txn = paymentService.inquireTransaction(payment.getProviderOrderId());
                if (txn.isEmpty()) {
                    notFound++;
                    paymentMetrics.reconciliation("not_found");
                    continue;
                }
                PaymentWebhookResult result = paymentService.reconcileTransaction(txn.get());
                switch (result) {
                    case SUCCESS -> {
                        paid++;
                        paymentMetrics.reconciliation("paid");
                    }
                    case FAILED -> {
                        declined++;
                        paymentMetrics.reconciliation("declined");
                    }
                    case PENDING -> {
                        pending++;
                        paymentMetrics.reconciliation("pending");
                    }
                    case LATE_CAPTURE -> {
                        lateCaptured++;
                        paymentMetrics.reconciliation("late_capture");
                    }
                    case DUPLICATE -> {
                        duplicate++;
                        paymentMetrics.reconciliation("duplicate");
                    }
                    default -> {
                        ignored++;
                        paymentMetrics.reconciliation("ignored");
                    }
                }
            } catch (Exception ex) {
                errors++;
                paymentMetrics.reconciliation("error");
                log.error("Payment reconciliation failed for payment {} (providerOrderId={})",
                        payment.getId(), payment.getProviderOrderId(), ex);
                alertService.raise(
                        AlertType.PAYMENT_RECONCILIATION_ERROR,
                        AlertSeverity.WARNING,
                        "Payment reconciliation inquiry failed for payment " + payment.getId(),
                        "payment:" + payment.getId(),
                        java.util.Map.of("paymentId", payment.getId(),
                                "providerOrderId", String.valueOf(payment.getProviderOrderId())));
            }
        }

        return new PaymentReconciliationReport(
                checked, paid, declined, pending, lateCaptured, notFound, duplicate, ignored, errors,
                startedAt, Instant.now());
    }
}
