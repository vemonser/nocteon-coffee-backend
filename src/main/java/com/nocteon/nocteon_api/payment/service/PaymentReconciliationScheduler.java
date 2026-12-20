package com.nocteon.nocteon_api.payment.service;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.nocteon.nocteon_api.common.scheduling.SchedulerLock;
import com.nocteon.nocteon_api.payment.dto.response.PaymentReconciliationReport;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentReconciliationScheduler {

    private static final String JOB = "payment-reconciliation";

    private final PaymentReconciliationService reconciliationService;
    private final SchedulerLock schedulerLock;

    @Value("${application.paymob.reconcile-enabled:false}")
    private boolean enabled;

    @Scheduled(fixedDelayString = "${application.paymob.reconcile-interval-ms:600000}")
    public void run() {
        if (!enabled) {
            return;
        }
        String lease = schedulerLock.tryAcquire(JOB, Duration.ofMinutes(9));
        if (lease == null) {
            log.debug("Payment reconciliation is running on another instance, skipping this tick");
            return;
        }
        try {
            PaymentReconciliationReport report = reconciliationService.reconcilePendingPayments();
            log.info("Payment reconciliation: checked={} paid={} declined={} pending={} lateCaptured={} "
                            + "notFound={} duplicate={} ignored={} errors={}",
                    report.checked(), report.paid(), report.declined(), report.pending(),
                    report.lateCaptured(), report.notFound(), report.duplicate(), report.ignored(), report.errors());
        } catch (Exception ex) {
            log.error("Payment reconciliation run failed", ex);
        } finally {
            schedulerLock.release(JOB, lease);
        }
    }
}
