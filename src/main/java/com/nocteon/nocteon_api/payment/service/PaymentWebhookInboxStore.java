package com.nocteon.nocteon_api.payment.service;

import java.time.Instant;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.nocteon.nocteon_api.payment.entity.PaymentWebhookEvent;
import com.nocteon.nocteon_api.payment.enums.PaymentWebhookResult;
import com.nocteon.nocteon_api.payment.enums.WebhookInboxStatus;
import com.nocteon.nocteon_api.payment.repository.PaymentWebhookEventRepository;

import lombok.RequiredArgsConstructor;

/**
 * Inbox row writes. Each method is called outside a business transaction (the
 * inbox service itself is not transactional), so the raw row commits even if
 * payment processing later rolls back.
 */
@Component
@RequiredArgsConstructor
public class PaymentWebhookInboxStore {

    private static final int MAX_ERROR_LENGTH = 4000;

    private final PaymentWebhookEventRepository repository;

    @Transactional
    public PaymentWebhookEvent saveInitial(PaymentWebhookEvent event) {
        return repository.saveAndFlush(event);
    }

    @Transactional
    public void markReplayStarted(Long id, Instant at) {
        PaymentWebhookEvent event = repository.findById(id).orElseThrow();
        event.setReplayCount(event.getReplayCount() + 1);
        event.setLastReplayedAt(at);
        repository.save(event);
    }

    @Transactional
    public void markResult(Long id, WebhookInboxStatus status, PaymentWebhookResult result, String error) {
        PaymentWebhookEvent event = repository.findById(id).orElseThrow();
        event.setStatus(status);
        event.setResult(result);
        event.setErrorMessage(truncate(error));
        event.setProcessedAt(Instant.now());
        repository.save(event);
    }

    private String truncate(String error) {
        if (error == null) {
            return null;
        }
        return error.length() > MAX_ERROR_LENGTH ? error.substring(0, MAX_ERROR_LENGTH) : error;
    }
}
