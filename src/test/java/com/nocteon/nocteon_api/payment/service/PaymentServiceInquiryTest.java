package com.nocteon.nocteon_api.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import com.nocteon.nocteon_api.audit.service.AuditLogService;
import com.nocteon.nocteon_api.monitoring.metrics.PaymentMetrics;
import com.nocteon.nocteon_api.monitoring.service.AlertService;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.order.repository.OrderStatusHistoryRepository;
import com.nocteon.nocteon_api.payment.dto.request.PaymobOrderObj;
import com.nocteon.nocteon_api.payment.dto.request.PaymobTransactionObj;
import com.nocteon.nocteon_api.payment.exception.PaymentGatewayException;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.product.service.InventoryMovementService;
import com.nocteon.nocteon_api.promoCode.service.PromoCodeService;

class PaymentServiceInquiryTest {

    private RestTemplate restTemplate;
    private PaymentMetrics paymentMetrics;
    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        paymentMetrics = mock(PaymentMetrics.class);
        paymentService = new PaymentService(
                restTemplate,
                mock(PaymentRepository.class),
                mock(OrderRepository.class),
                mock(ProductVariantRepository.class),
                mock(InventoryMovementService.class),
                mock(ApplicationEventPublisher.class),
                mock(AuditLogService.class),
                mock(PromoCodeService.class),
                mock(OrderStatusHistoryRepository.class),
                paymentMetrics,
                mock(AlertService.class));
        ReflectionTestUtils.setField(paymentService, "apiKey", "api-key");
        when(restTemplate.postForObject(eq("https://accept.paymob.com/api/auth/tokens"), any(), eq(Map.class)))
                .thenReturn(Map.of("token", "auth-token"));
    }

    @Test
    void inquiryCallsPaymobByProviderOrderIdWithBearerToken() {
        PaymobTransactionObj txn = new PaymobTransactionObj();
        txn.setId(990074L);
        txn.setSuccess(true);
        txn.setAmountCents(15000L);
        PaymobOrderObj order = new PaymobOrderObj();
        order.setId(900123L);
        txn.setOrder(order);
        when(restTemplate.exchange(
                eq("https://accept.paymob.com/api/ecommerce/orders/transaction_inquiry"),
                eq(org.springframework.http.HttpMethod.POST),
                any(HttpEntity.class),
                eq(PaymobTransactionObj.class)))
                .thenReturn(ResponseEntity.ok(txn));

        Optional<PaymobTransactionObj> result = paymentService.inquireTransaction("900123");

        assertThat(result).isPresent();
        assertThat(result.get().getId()).isEqualTo(990074L);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<HttpEntity<Map<String, Object>>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(
                eq("https://accept.paymob.com/api/ecommerce/orders/transaction_inquiry"),
                eq(org.springframework.http.HttpMethod.POST),
                captor.capture(),
                eq(PaymobTransactionObj.class));
        assertThat(captor.getValue().getBody()).containsEntry("order_id", "900123");
        assertThat(captor.getValue().getHeaders().getFirst(HttpHeaders.AUTHORIZATION)).isEqualTo("Bearer auth-token");
    }

    @Test
    void aMissingGatewayTransactionIsEmptyNotAnOutage() {
        when(restTemplate.exchange(any(String.class), eq(org.springframework.http.HttpMethod.POST),
                any(HttpEntity.class), eq(PaymobTransactionObj.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found",
                        HttpHeaders.EMPTY, new byte[0], null));

        assertThat(paymentService.inquireTransaction("999")).isEmpty();
    }

    @Test
    void aGatewayTransportFailureIsA502AndCountsAsGatewayError() {
        when(restTemplate.exchange(any(String.class), eq(org.springframework.http.HttpMethod.POST),
                any(HttpEntity.class), eq(PaymobTransactionObj.class)))
                .thenThrow(new ResourceAccessException("connection refused"));

        assertThatThrownBy(() -> paymentService.inquireTransaction("999"))
                .isInstanceOf(PaymentGatewayException.class);
        verify(paymentMetrics).gatewayError("inquiry");
    }

    @Test
    void blankProviderOrderIdDoesNotCallGateway() {
        assertThat(paymentService.inquireTransaction(" ")).isEmpty();
        verify(restTemplate, org.mockito.Mockito.never())
                .postForObject(any(String.class), any(), eq(Map.class));
    }
}
