package com.nocteon.nocteon_api.order.scheduler;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.nocteon.nocteon_api.common.scheduling.SchedulerLock;
import com.nocteon.nocteon_api.order.service.UnpaidOrderExpiryService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Thin trigger for the unpaid-order sweep — all behaviour lives in
 * {@link UnpaidOrderExpiryService}, which is unit-tested directly.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class UnpaidOrderExpiryScheduler {

    private static final String JOB = "unpaid-order-expiry";

    private final UnpaidOrderExpiryService expiryService;

    @Value("${application.orders.expiry-enabled:true}")
    private boolean expiryEnabled;

    private final SchedulerLock schedulerLock;

    @Scheduled(cron = "0 */15 * * * *")
    public void releaseExpiredCheckouts() {
        if (!expiryEnabled) {
            log.debug("Unpaid-order expiry is disabled, skipping the sweep");
            return;
        }
        String lease = schedulerLock.tryAcquire(JOB, Duration.ofMinutes(14));
            if (lease == null) {
            log.debug("Unpaid-order expiry is running on another instance, skipping this tick");
            return;
        }
        try {
            int released = expiryService.cancelExpiredUnpaidOrders();
            log.info("Unpaid-order sweep finished, released={}", released);
        } finally {
            schedulerLock.release(JOB, lease);
        }
    }
}
