package com.nocteon.nocteon_api.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import com.nocteon.nocteon_api.audit.service.AuditLogService;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.payment.entity.Payment;
import com.nocteon.nocteon_api.payment.exception.PaymentGatewayException;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;
import com.nocteon.nocteon_api.payment.service.PaymentService;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.product.service.InventoryMovementService;
import com.nocteon.nocteon_api.promoCode.service.PromoCodeService;

@ExtendWith(MockitoExtension.class)
class PaymentGatewayFailureTest {

    @Mock private RestTemplate restTemplate;
    @Mock private PaymentRepository paymentRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private ProductVariantRepository variantRepository;
    @Mock private InventoryMovementService inventoryService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private AuditLogService auditLogService;
    @Mock private PromoCodeService promoCodeService;
    @Mock private com.nocteon.nocteon_api.monitoring.metrics.PaymentMetrics paymentMetrics;
    @Mock private com.nocteon.nocteon_api.monitoring.service.AlertService alertService;

    @InjectMocks
    private PaymentService paymentService;

    @Test
    void aGatewayOutageIsA502NotA500() {
        Order order = Order.builder()
                .id(1L)
                .totalAmount(new BigDecimal("100.00"))
                .build();
        when(paymentRepository.countByOrderId(1L)).thenReturn(0);
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(restTemplate.postForObject(anyString(), any(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("connection refused"));

        assertThatThrownBy(() -> paymentService.initiatePayment(
                order, "Sara", "Ahmed", "sara@example.test", "01000000000"))
                .isInstanceOfSatisfying(PaymentGatewayException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }
}
