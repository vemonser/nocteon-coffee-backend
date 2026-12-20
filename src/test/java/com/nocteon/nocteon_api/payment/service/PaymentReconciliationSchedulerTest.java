package com.nocteon.nocteon_api.payment.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.nocteon.nocteon_api.common.scheduling.SchedulerLock;
import com.nocteon.nocteon_api.payment.dto.response.PaymentReconciliationReport;

class PaymentReconciliationSchedulerTest {

    @Test
    void disabledJobDoesNothing() {
        PaymentReconciliationService service = mock(PaymentReconciliationService.class);
        SchedulerLock lock = mock(SchedulerLock.class);
        PaymentReconciliationScheduler scheduler = new PaymentReconciliationScheduler(service, lock);
        ReflectionTestUtils.setField(scheduler, "enabled", false);

        scheduler.run();

        verify(service, never()).reconcilePendingPayments();
        verify(lock, never()).tryAcquire(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void enabledJobRunsUnderLeaseAndReleasesIt() {
        PaymentReconciliationService service = mock(PaymentReconciliationService.class);
        SchedulerLock lock = mock(SchedulerLock.class);
        PaymentReconciliationScheduler scheduler = new PaymentReconciliationScheduler(service, lock);
        ReflectionTestUtils.setField(scheduler, "enabled", true);
        when(lock.tryAcquire("payment-reconciliation", Duration.ofMinutes(9))).thenReturn("lease-1");
        when(service.reconcilePendingPayments()).thenReturn(
                new PaymentReconciliationReport(1, 1, 0, 0, 0, 0, 0, 0, 0, null, null));

        scheduler.run();

        verify(service).reconcilePendingPayments();
        verify(lock).release("payment-reconciliation", "lease-1");
    }

    @Test
    void aLostLeaseSkipsTheRun() {
        PaymentReconciliationService service = mock(PaymentReconciliationService.class);
        SchedulerLock lock = mock(SchedulerLock.class);
        PaymentReconciliationScheduler scheduler = new PaymentReconciliationScheduler(service, lock);
        ReflectionTestUtils.setField(scheduler, "enabled", true);
        when(lock.tryAcquire("payment-reconciliation", Duration.ofMinutes(9))).thenReturn(null);

        scheduler.run();

        verify(service, never()).reconcilePendingPayments();
        verify(lock, never()).release(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
    }
}
