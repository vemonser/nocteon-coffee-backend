package com.nocteon.nocteon_api.payment.controller;

import java.time.Duration;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.nocteon.nocteon_api.common.dto.ApiResponse;
import com.nocteon.nocteon_api.payment.dto.response.PaymentReconciliationReport;
import com.nocteon.nocteon_api.common.scheduling.SchedulerLock;
import com.nocteon.nocteon_api.payment.exception.ReconciliationInProgressException;
import com.nocteon.nocteon_api.payment.service.PaymentReconciliationService;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/dashboard/payments")
@RequiredArgsConstructor
public class PaymentReconciliationController {

    private final PaymentReconciliationService reconciliationService;
    private final SchedulerLock schedulerLock;

    @PostMapping("/reconcile")
    @PreAuthorize("hasAuthority('finance:reconcile')")
    public ResponseEntity<ApiResponse<PaymentReconciliationReport>> reconcile() {
        String lease = schedulerLock.tryAcquire("payment-reconciliation", Duration.ofMinutes(9));
        if (lease == null) {
            throw new ReconciliationInProgressException();
        }
        try {
            return ResponseEntity.ok(ApiResponse.success(
                    reconciliationService.reconcilePendingPayments(),
                    "Payment reconciliation completed"));
        } finally {
            schedulerLock.release("payment-reconciliation", lease);
        }
    }
}
