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

/** Parameters for the customer "payment declined — retry" email, including the order link. */
@Component
@RequiredArgsConstructor
public class PaymentFailedDataProvider implements EmailTemplateDataProvider {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final MessageSource messageSource;
    private final OrderEmailLinks orderEmailLinks;

    @Override
    public EmailType supports() {
        return EmailType.PAYMENT_FAILED;
    }

    @Override
    public Map<String, Object> buildParams(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalStateException("Order not found: " + orderId));
        Payment payment = paymentRepository
                .findFirstByOrderIdAndStatusOrderByAttemptNumberDesc(orderId, PaymentStatus.FAILED)
                .orElse(null);

        String customerName = order.getUser() != null && order.getUser().getProfile() != null
                && order.getUser().getProfile().getFullName() != null
                && !order.getUser().getProfile().getFullName().isBlank()
                ? order.getUser().getProfile().getFullName()
                : order.getUser() != null ? order.getUser().getUsername() : "";
        String orderUrl = orderEmailLinks.orderUrl(orderId);
        Locale locale = LocaleContextHolder.getLocale();

        Map<String, Object> params = new HashMap<>();
        params.put("customerName", customerName);
        params.put("recipientEmail", order.getUser() != null ? order.getUser().getEmail() : null);
        params.put("orderId", orderId);
        params.put("orderNumber", order.getOrderNumber());
        params.put("orderUrl", orderUrl);
        params.put("retryUrl", orderEmailLinks.retryUrl(orderId));
        params.put("total", order.getTotalAmount() != null ? order.getTotalAmount().toString() : "0.00");
        params.put("amount", payment != null && payment.getAmount() != null
                ? payment.getAmount().toString()
                : params.get("total"));
        params.put("currency", payment != null && payment.getCurrency() != null ? payment.getCurrency() : "EGP");
        params.put("subject", messageSource.getMessage(
                "email.paymentFailed.subject",
                new Object[] { order.getOrderNumber() },
                locale));
        return params;
    }
}
