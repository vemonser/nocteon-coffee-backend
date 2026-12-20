package com.nocteon.nocteon_api.payment.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.nocteon.nocteon_api.payment.entity.PaymentWebhookEvent;
import com.nocteon.nocteon_api.payment.enums.WebhookInboxStatus;

public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEvent, Long> {

    Page<PaymentWebhookEvent> findAllByOrderByReceivedAtDescIdDesc(Pageable pageable);

    Page<PaymentWebhookEvent> findByStatusOrderByReceivedAtDescIdDesc(WebhookInboxStatus status, Pageable pageable);
}
