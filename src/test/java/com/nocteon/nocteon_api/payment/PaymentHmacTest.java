package com.nocteon.nocteon_api.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import com.nocteon.nocteon_api.audit.service.AuditLogService;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.payment.dto.request.PaymobTransactionObj;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;
import com.nocteon.nocteon_api.payment.service.PaymentService;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.product.service.InventoryMovementService;
import com.nocteon.nocteon_api.promoCode.service.PromoCodeService;

class PaymentHmacTest {

    @Test
    void aBlankSecretRefusesEveryWebhook() {
        PaymentService service = new PaymentService(
                mock(RestTemplate.class),
                mock(PaymentRepository.class),
                mock(OrderRepository.class),
                mock(ProductVariantRepository.class),
                mock(InventoryMovementService.class),
                mock(ApplicationEventPublisher.class),
                mock(AuditLogService.class),
                mock(PromoCodeService.class),
                mock(com.nocteon.nocteon_api.order.repository.OrderStatusHistoryRepository.class),
                mock(com.nocteon.nocteon_api.monitoring.metrics.PaymentMetrics.class),
                mock(com.nocteon.nocteon_api.monitoring.service.AlertService.class));
        ReflectionTestUtils.setField(service, "hmacSecret", "");

        Boolean valid = ReflectionTestUtils.invokeMethod(
                service, "verifyHmac", new PaymobTransactionObj(), "00");

        assertThat(valid).isFalse();
    }
}
