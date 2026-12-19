package com.nocteon.nocteon_api.mail.dataProvider;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

import com.nocteon.nocteon_api.mail.enums.EmailType;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.payment.entity.Payment;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class PaymentSuccessDataProvider implements EmailTemplateDataProvider {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final MessageSource messageSource;
    private final OrderEmailLinks orderEmailLinks;

    @Override
    public EmailType supports() {
        return EmailType.PAYMENT_SUCCESS;
    }

    @Override
    public Map<String, Object> buildParams(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalStateException("Order not found: " + orderId));

        Payment payment = paymentRepository
                .findFirstByOrderIdAndStatusOrderByPaidAtDesc(orderId, PaymentStatus.PAID)
                .orElseThrow(() -> new IllegalStateException("No successful payment found for order: " + orderId));

        String customerName = order.getUser() != null
                && order.getUser().getProfile() != null
                && order.getUser().getProfile().getFullName() != null
                && !order.getUser().getProfile().getFullName().isBlank()
                ? order.getUser().getProfile().getFullName()
                : order.getUser() != null ? order.getUser().getUsername() : "";
        Locale locale = LocaleContextHolder.getLocale();

        Map<String, Object> params = new HashMap<>();
        params.put("customerName", customerName);
        params.put("recipientEmail", order.getUser() != null ? order.getUser().getEmail() : null);
        params.put("orderId", order.getId());
        params.put("orderNumber", order.getOrderNumber());
        params.put("orderUrl", orderEmailLinks.orderUrl(order.getId()));
        params.put("transactionId", payment.getProviderPaymentId());
        params.put("amount", payment.getAmount().toString());
        params.put("currency", payment.getCurrency());
        params.put("paidAt", payment.getPaidAt().toString());
        params.put("subject", messageSource.getMessage(
                "email.paymentSuccess.subject",
                new Object[] { order.getOrderNumber() },
                locale));
        return params;
    }
}
