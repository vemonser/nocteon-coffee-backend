package com.nocteon.nocteon_api.payment.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.time.Instant;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.nocteon.nocteon_api.payment.entity.PaymentWebhookEvent;
import com.nocteon.nocteon_api.payment.enums.WebhookInboxStatus;

public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEvent, Long> {

    Page<PaymentWebhookEvent> findAllByOrderByReceivedAtDescIdDesc(Pageable pageable);

    Page<PaymentWebhookEvent> findByStatusOrderByReceivedAtDescIdDesc(WebhookInboxStatus status, Pageable pageable);

    /** Atomic replay counter increment: concurrent replays cannot lose an update. */
    @Modifying
    @Query("UPDATE PaymentWebhookEvent e SET e.replayCount = e.replayCount + 1, "
            + "e.lastReplayedAt = :at, e.updatedAt = :at WHERE e.id = :id")
    int markReplayStarted(@Param("id") Long id, @Param("at") Instant at);
}
