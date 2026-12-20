package com.nocteon.nocteon_api.payment.service;

import java.time.Instant;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nocteon.nocteon_api.common.dto.PageResponse;
import com.nocteon.nocteon_api.payment.dto.request.PaymobCallbackRequest;
import com.nocteon.nocteon_api.payment.dto.request.PaymobTransactionObj;
import com.nocteon.nocteon_api.payment.dto.response.PaymentWebhookEventDetailResponse;
import com.nocteon.nocteon_api.payment.dto.response.PaymentWebhookEventResponse;
import com.nocteon.nocteon_api.payment.entity.PaymentWebhookEvent;
import com.nocteon.nocteon_api.payment.enums.PaymentWebhookResult;
import com.nocteon.nocteon_api.payment.enums.WebhookInboxStatus;
import com.nocteon.nocteon_api.payment.exception.InvalidWebhookPayloadException;
import com.nocteon.nocteon_api.payment.exception.PaymentWebhookEventNotFoundException;
import com.nocteon.nocteon_api.payment.repository.PaymentWebhookEventRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Stores every raw Paymob webhook before processing and exposes replay.
 *
 * <p>The raw row is saved in its own short transaction before PaymentService
 * runs, so a processing failure still leaves evidence. Replay sends the stored
 * raw payload + HMAC through the same handleCallback path: the HMAC is checked
 * again and duplicate/idempotency guards still apply, so replay cannot create a
 * second capture or bypass signature verification.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentWebhookInboxService {

    private final PaymentWebhookEventRepository repository;
    private final PaymentWebhookInboxStore store;
    private final PaymentService paymentService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public PaymentWebhookResult receive(String hmac, String rawBody) {
        PaymobCallbackRequest payload;
        try {
            payload = objectMapper.readValue(rawBody, PaymobCallbackRequest.class);
            if (payload == null) {
                throw new InvalidWebhookPayloadException();
            }
        } catch (JsonProcessingException ex) {
            saveInvalidPayload(hmac, rawBody, "Invalid JSON: " + ex.getOriginalMessage());
            throw new InvalidWebhookPayloadException();
        } catch (InvalidWebhookPayloadException ex) {
            saveInvalidPayload(hmac, rawBody, "Payload was JSON null");
            throw ex;
        }

        PaymobTransactionObj txn = payload.getObj();
        PaymentWebhookEvent event = store.saveInitial(PaymentWebhookEvent.builder()
                .providerTransactionId(txn != null && txn.getId() != null ? txn.getId().toString() : null)
                .providerOrderId(txn != null && txn.getOrder() != null && txn.getOrder().getId() != null
                        ? txn.getOrder().getId().toString()
                        : null)
                .eventType(payload.getType())
                .receivedHmac(truncateHmac(hmac))
                .rawPayload(rawBody == null ? "" : rawBody)
                .status(WebhookInboxStatus.RECEIVED)
                .replayCount(0)
                .receivedAt(Instant.now())
                .build());

        return process(event, payload);
    }

    private void saveInvalidPayload(String hmac, String rawBody, String error) {
        store.saveInitial(PaymentWebhookEvent.builder()
                .receivedHmac(truncateHmac(hmac))
                .rawPayload(rawBody == null ? "" : rawBody)
                .status(WebhookInboxStatus.FAILED)
                .errorMessage(error)
                .processedAt(Instant.now())
                .replayCount(0)
                .receivedAt(Instant.now())
                .build());
    }

    private static String truncateHmac(String hmac) {
        if (hmac == null) {
            return null;
        }
        return hmac.length() > 512 ? hmac.substring(0, 512) : hmac;
    }

    public PaymentWebhookResult replay(Long id) {
        PaymentWebhookEvent event = repository.findById(id)
                .orElseThrow(PaymentWebhookEventNotFoundException::new);
        store.markReplayStarted(id, Instant.now());
        PaymobCallbackRequest payload;
        try {
            payload = objectMapper.readValue(event.getRawPayload(), PaymobCallbackRequest.class);
            if (payload == null) {
                store.markResult(id, WebhookInboxStatus.FAILED, null, "Stored payload was JSON null");
                throw new InvalidWebhookPayloadException();
            }
        } catch (JsonProcessingException ex) {
            store.markResult(id, WebhookInboxStatus.FAILED, null, "Invalid stored JSON: " + ex.getOriginalMessage());
            throw new InvalidWebhookPayloadException();
        }
        return process(event, payload);
    }

    private PaymentWebhookResult process(PaymentWebhookEvent event, PaymobCallbackRequest payload) {
        try {
            PaymentWebhookResult result = paymentService.handleCallback(event.getReceivedHmac(), payload);
            store.markResult(event.getId(), statusFor(result), result, null);
            return result;
        } catch (RuntimeException ex) {
            try {
                store.markResult(event.getId(), WebhookInboxStatus.FAILED, null, ex.getMessage());
            } catch (Exception markingFailure) {
                log.error("Could not mark webhook event {} as FAILED", event.getId(), markingFailure);
            }
            throw ex;
        }
    }

    private WebhookInboxStatus statusFor(PaymentWebhookResult result) {
        return switch (result) {
            case SUCCESS, FAILED, LATE_CAPTURE -> WebhookInboxStatus.PROCESSED;
            case INVALID_HMAC -> WebhookInboxStatus.INVALID_SIGNATURE;
            case DUPLICATE, PENDING, MISSING_PAYLOAD, MISSING_ORDER, UNKNOWN_PAYMENT, AMOUNT_MISMATCH ->
                    WebhookInboxStatus.IGNORED;
        };
    }

    @Transactional(readOnly = true)
    public PageResponse<PaymentWebhookEventResponse> list(int page, int size, WebhookInboxStatus status) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        Pageable pageable = PageRequest.of(safePage, safeSize,
                Sort.by(Sort.Direction.DESC, "receivedAt").and(Sort.by(Sort.Direction.DESC, "id")));
        Page<PaymentWebhookEvent> events = status == null
                ? repository.findAllByOrderByReceivedAtDescIdDesc(pageable)
                : repository.findByStatusOrderByReceivedAtDescIdDesc(status, pageable);
        return PageResponse.of(events, this::toResponse);
    }

    @Transactional(readOnly = true)
    public PaymentWebhookEventDetailResponse get(Long id) {
        return toDetail(repository.findById(id).orElseThrow(PaymentWebhookEventNotFoundException::new));
    }

    private PaymentWebhookEventResponse toResponse(PaymentWebhookEvent event) {
        return new PaymentWebhookEventResponse(
                event.getId(),
                event.getProviderTransactionId(),
                event.getProviderOrderId(),
                event.getEventType(),
                event.getStatus(),
                event.getResult(),
                event.getErrorMessage(),
                event.getReplayCount(),
                event.getReceivedAt(),
                event.getProcessedAt(),
                event.getLastReplayedAt());
    }

    private PaymentWebhookEventDetailResponse toDetail(PaymentWebhookEvent event) {
        return new PaymentWebhookEventDetailResponse(
                event.getId(),
                event.getProviderTransactionId(),
                event.getProviderOrderId(),
                event.getEventType(),
                event.getReceivedHmac(),
                event.getRawPayload(),
                event.getStatus(),
                event.getResult(),
                event.getErrorMessage(),
                event.getReplayCount(),
                event.getReceivedAt(),
                event.getProcessedAt(),
                event.getLastReplayedAt());
    }
}
