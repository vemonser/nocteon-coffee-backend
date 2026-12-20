package com.nocteon.nocteon_api.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import com.nocteon.nocteon_api.payment.entity.PaymentWebhookEvent;
import com.nocteon.nocteon_api.payment.enums.PaymentWebhookResult;
import com.nocteon.nocteon_api.payment.enums.WebhookInboxStatus;
import com.nocteon.nocteon_api.payment.exception.InvalidWebhookPayloadException;
import com.nocteon.nocteon_api.payment.repository.PaymentWebhookEventRepository;

class PaymentWebhookInboxServiceTest {

    private PaymentWebhookEventRepository repository;
    private PaymentWebhookInboxStore store;
    private PaymentService paymentService;
    private PaymentWebhookInboxService inboxService;

    @BeforeEach
    void setUp() {
        repository = mock(PaymentWebhookEventRepository.class);
        store = mock(PaymentWebhookInboxStore.class);
        paymentService = mock(PaymentService.class);
        inboxService = new PaymentWebhookInboxService(repository, store, paymentService);
        when(store.saveInitial(any(PaymentWebhookEvent.class))).thenAnswer(invocation -> {
            PaymentWebhookEvent event = invocation.getArgument(0);
            ReflectionTestUtils.setField(event, "id", 77L);
            return event;
        });
    }

    @Test
    void invalidJsonIsStoredFailedAndRejected() {
        assertThatThrownBy(() -> inboxService.receive("sig", "{not-json"))
                .isInstanceOf(InvalidWebhookPayloadException.class);

        ArgumentCaptor<PaymentWebhookEvent> captor = ArgumentCaptor.forClass(PaymentWebhookEvent.class);
        verify(store).saveInitial(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(WebhookInboxStatus.FAILED);
        assertThat(captor.getValue().getRawPayload()).isEqualTo("{not-json");
        assertThat(captor.getValue().getErrorMessage()).contains("Invalid JSON");
    }

    @Test
    void validWebhookIsStoredBeforeProcessingAndMarkedProcessed() {
        when(paymentService.handleCallback(eq("sig"), any())).thenReturn(PaymentWebhookResult.SUCCESS);
        String body = """
                {"type":"TRANSACTION","obj":{"id":123,"success":true,"amount_cents":1000,
                "order":{"id":456},"source_data":{"pan":"","sub_type":"","type":""}}}
                """;

        PaymentWebhookResult result = inboxService.receive("sig", body);

        assertThat(result).isEqualTo(PaymentWebhookResult.SUCCESS);
        verify(paymentService).handleCallback(eq("sig"), any());
        verify(store).markResult(eq(77L), eq(WebhookInboxStatus.PROCESSED),
                eq(PaymentWebhookResult.SUCCESS), isNull());
        ArgumentCaptor<PaymentWebhookEvent> captor = ArgumentCaptor.forClass(PaymentWebhookEvent.class);
        verify(store).saveInitial(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(WebhookInboxStatus.RECEIVED);
        assertThat(captor.getValue().getProviderTransactionId()).isEqualTo("123");
        assertThat(captor.getValue().getProviderOrderId()).isEqualTo("456");
    }

    @Test
    void invalidHmacMapsToInvalidSignatureInboxStatus() {
        when(paymentService.handleCallback(eq("bad"), any())).thenReturn(PaymentWebhookResult.INVALID_HMAC);
        String body = """
                {"type":"TRANSACTION","obj":{"id":123,"success":true,"amount_cents":1000,
                "order":{"id":456},"source_data":{"pan":"","sub_type":"","type":""}}}
                """;

        inboxService.receive("bad", body);

        verify(store).markResult(eq(77L), eq(WebhookInboxStatus.INVALID_SIGNATURE),
                eq(PaymentWebhookResult.INVALID_HMAC), isNull());
    }

    @Test
    void processingFailureMarksFailedAndRethrows() {
        when(paymentService.handleCallback(eq("sig"), any())).thenThrow(new IllegalStateException("db down"));
        String body = """
                {"type":"TRANSACTION","obj":{"id":123,"success":true,"amount_cents":1000,
                "order":{"id":456},"source_data":{"pan":"","sub_type":"","type":""}}}
                """;

        assertThatThrownBy(() -> inboxService.receive("sig", body))
                .isInstanceOf(IllegalStateException.class);

        verify(store).markResult(eq(77L), eq(WebhookInboxStatus.FAILED), isNull(), eq("db down"));
    }

    @Test
    void replayIncrementsCounterAndReusesStoredHmacAndPayload() {
        PaymentWebhookEvent event = PaymentWebhookEvent.builder()
                .id(12L)
                .receivedHmac("stored-hmac")
                .rawPayload("""
                        {"type":"TRANSACTION","obj":{"id":123,"success":true,"amount_cents":1000,
                        "order":{"id":456},"source_data":{"pan":"","sub_type":"","type":""}}}
                        """)
                .status(WebhookInboxStatus.FAILED)
                .replayCount(0)
                .build();
        when(repository.findById(12L)).thenReturn(java.util.Optional.of(event));
        when(paymentService.handleCallback(eq("stored-hmac"), any())).thenReturn(PaymentWebhookResult.SUCCESS);

        PaymentWebhookResult result = inboxService.replay(12L);

        assertThat(result).isEqualTo(PaymentWebhookResult.SUCCESS);
        verify(store).markReplayStarted(eq(12L), any());
        verify(store).markResult(eq(12L), eq(WebhookInboxStatus.PROCESSED),
                eq(PaymentWebhookResult.SUCCESS), isNull());
    }
}
