package com.nocteon.nocteon_api.order.service;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.entity.OrderItem;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductTranslation;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CustomerOrderLookup {

    public static final String LOGIN_REQUIRED =
            "The visitor is not logged in, so you cannot see any orders. Ask them to log in first. "
                    + "Never invent order details.";

    public static final String ORDER_UNAVAILABLE =
            "Order information is unavailable right now. Tell the visitor to try again later and "
                    + "do not invent order details.";

    static final String NO_ORDERS = "No orders found for this customer.";

    static final String NOT_FOUND = "No order with that number was found for this customer.";

    static final String BLANK_ORDER_NUMBER =
            "No order number was provided. Ask the visitor for the order number from their "
                    + "confirmation email and do not guess.";

    private static final int DEFAULT_LIMIT = 3;
    private static final int MAX_LIMIT = 5;

    private final OrderRepository orderRepository;

    @Transactional(readOnly = true)
    public String recentOrders(Long userId, Integer limit, String language) {
        if (userId == null) {
            return LOGIN_REQUIRED;
        }
        int size = clamp(limit);
        Pageable pageable = PageRequest.of(0, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        Page<Order> page = orderRepository.findByUserId(userId, pageable);
        if (page == null || page.getContent().isEmpty()) {
            return NO_ORDERS;
        }

        StringBuilder result = new StringBuilder("Recent orders (newest first):");
        for (Order order : page.getContent()) {
            result.append("\n- ")
                    .append(order.getOrderNumber())
                    .append(" | status=").append(order.getStatus())
                    .append(" | payment=").append(order.getPaymentStatus())
                    .append(" | placed=").append(order.getCreatedAt())
                    .append(" | items=").append(itemSummary(order, language));
        }
        return result.toString();
    }

    @Transactional(readOnly = true)
    public String orderStatus(Long userId, String orderNumber, String language) {
        if (userId == null) {
            return LOGIN_REQUIRED;
        }
        if (!StringUtils.hasText(orderNumber)) {
            return BLANK_ORDER_NUMBER;
        }
        Order order = orderRepository
                .findByOrderNumberAndUserId(orderNumber.trim(), userId)
                .orElse(null);
        if (order == null) {
            return NOT_FOUND;
        }

        return "Order " + order.getOrderNumber()
                + "\nStatus: " + order.getStatus()
                + "\nPayment: " + order.getPaymentStatus()
                + "\nPlaced: " + order.getCreatedAt()
                + "\nItems: " + itemSummary(order, language)
                + "\nShipment: " + shipmentSummary(order);
    }

    private static int clamp(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        return Math.min(Math.max(limit, 1), MAX_LIMIT);
    }

    private static String itemSummary(Order order, String language) {
        if (order.getItems() == null || order.getItems().isEmpty()) {
            return "none";
        }
        return order.getItems().stream()
                .map(item -> productName(item, language) + " x" + item.getQuantity())
                .collect(Collectors.joining(", "));
    }

    private static String productName(OrderItem item, String language) {
        if (item == null || item.getProductVariant() == null || item.getProductVariant().getProduct() == null) {
            return "unknown";
        }
        Product product = item.getProductVariant().getProduct();
        if (product.getTranslations() == null || product.getTranslations().isEmpty()) {
            return product.getSlug() == null ? "unknown" : product.getSlug();
        }
        String wanted = StringUtils.hasText(language) ? language.trim().toLowerCase() : "en";
        String name = translationName(product, wanted);
        if (!StringUtils.hasText(name)) {
            name = translationName(product, "en");
        }
        if (!StringUtils.hasText(name)) {
            name = product.getTranslations().iterator().next().getName();
        }
        return StringUtils.hasText(name) ? name
                : (product.getSlug() == null ? "unknown" : product.getSlug());
    }

    private static String translationName(Product product, String language) {
        return product.getTranslations().stream()
                .filter(t -> t != null && language.equalsIgnoreCase(t.getLanguage()))
                .map(ProductTranslation::getName)
                .filter(StringUtils::hasText)
                .findFirst()
                .orElse(null);
    }

    private static String shipmentSummary(Order order) {
        List<String> parts = new ArrayList<>();
        add(parts, "carrier", order.getCarrier());
        add(parts, "trackingNumber", order.getTrackingNumber());
        add(parts, "trackingUrl", order.getTrackingUrl());
        if (order.getShippedAt() != null) {
            parts.add("shippedAt=" + order.getShippedAt());
        }
        if (order.getEstimatedDeliveryAt() != null) {
            parts.add("estimatedDeliveryAt=" + order.getEstimatedDeliveryAt());
        }
        if (order.getDeliveredAt() != null) {
            parts.add("deliveredAt=" + order.getDeliveredAt());
        }
        return parts.isEmpty() ? "no tracking information available" : String.join(" | ", parts);
    }

    private static void add(List<String> parts, String label, String value) {
        if (StringUtils.hasText(value)) {
            parts.add(label + "=" + value.trim());
        }
    }
}
