package com.nocteon.nocteon_api.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import com.nocteon.nocteon_api.address.entity.Address;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.entity.OrderItem;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductTranslation;
import com.nocteon.nocteon_api.product.entity.ProductVariant;

@ExtendWith(MockitoExtension.class)
class CustomerOrderLookupTest {

    @Mock private OrderRepository orderRepository;

    private CustomerOrderLookup lookup;

    @BeforeEach
    void setUp() {
        lookup = new CustomerOrderLookup(orderRepository);
    }

    @Test
    void recentOrdersFormatsStatusItemsAndShipmentWithoutPii() {
        when(orderRepository.findByUserId(eq(7L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(orderWithItem())));

        String result = lookup.recentOrders(7L, 3, "en");

        assertThat(result)
                .contains("ORD-1")
                .contains("DELIVERED")
                .contains("PAID")
                .contains("Brazil Mogiana")
                .contains("x2")
                .doesNotContain("secret@example.test")
                .doesNotContain("secretuser")
                .doesNotContain("+201000000000")
                .doesNotContain("Secret Street")
                .doesNotContain("Secret Name");
    }

    @Test
    void limitIsClampedBetweenOneAndFiveAndDefaultsToThree() {
        when(orderRepository.findByUserId(eq(7L), any(Pageable.class))).thenReturn(Page.empty());

        lookup.recentOrders(7L, null, "en");
        lookup.recentOrders(7L, 99, "en");
        lookup.recentOrders(7L, 0, "en");

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(orderRepository, org.mockito.Mockito.times(3)).findByUserId(eq(7L), captor.capture());
        assertThat(captor.getAllValues()).extracting(Pageable::getPageSize).containsExactly(3, 5, 1);
    }

    @Test
    void noOrdersReturnsClearMessage() {
        when(orderRepository.findByUserId(eq(7L), any(Pageable.class))).thenReturn(Page.empty());

        assertThat(lookup.recentOrders(7L, 3, "en")).isEqualTo("No orders found for this customer.");
    }

    @Test
    void orderStatusFormatsShipmentAndItemsWithoutPii() {
        when(orderRepository.findByOrderNumberAndUserId("ORD-1", 7L)).thenReturn(Optional.of(orderWithItem()));

        String result = lookup.orderStatus(7L, "ORD-1", "en");

        assertThat(result)
                .contains("ORD-1")
                .contains("DELIVERED")
                .contains("PAID")
                .contains("Brazil Mogiana")
                .contains("x2")
                .contains("Bosta")
                .contains("TRK-1")
                .contains("https://track.example/TRK-1")
                .contains("2026-12-02T09:00:00Z")
                .contains("2026-12-03T12:00:00Z")
                .doesNotContain("secret@example.test")
                .doesNotContain("secretuser")
                .doesNotContain("+201000000000")
                .doesNotContain("Secret Street")
                .doesNotContain("Secret Name");
    }

    @Test
    void otherUsersOrderIsReportedNotFoundWithoutDisclosure() {
        when(orderRepository.findByOrderNumberAndUserId("ORD-2", 7L)).thenReturn(Optional.empty());

        assertThat(lookup.orderStatus(7L, "ORD-2", "en"))
                .isEqualTo("No order with that number was found for this customer.");
    }

    @Test
    void blankOrderNumberAsksForItWithoutQuerying() {
        String result = lookup.orderStatus(7L, "   ", "en");

        assertThat(result.toLowerCase()).contains("order number");
        verify(orderRepository, never()).findByOrderNumberAndUserId(any(), any());
    }

    private static Order orderWithItem() {
        Product product = Product.builder()
                .id(1L)
                .slug("brazil-mogiana")
                .translations(Set.of(ProductTranslation.builder()
                        .language("en").name("Brazil Mogiana").build()))
                .build();
        ProductVariant variant = ProductVariant.builder()
                .id(2L)
                .product(product)
                .sku("SKU-1")
                .price(new BigDecimal("250.00"))
                .build();
        OrderItem item = OrderItem.builder()
                .id(3L)
                .productVariant(variant)
                .quantity(2)
                .unitPrice(new BigDecimal("250.00"))
                .totalPrice(new BigDecimal("500.00"))
                .build();
        return Order.builder()
                .id(5L)
                .orderNumber("ORD-1")
                .status(OrderStatus.DELIVERED)
                .paymentStatus(PaymentStatus.PAID)
                .createdAt(Instant.parse("2026-12-01T10:15:30Z"))
                .carrier("Bosta")
                .trackingNumber("TRK-1")
                .trackingUrl("https://track.example/TRK-1")
                .shippedAt(Instant.parse("2026-12-02T09:00:00Z"))
                .estimatedDeliveryAt(Instant.parse("2026-12-04T12:00:00Z"))
                .deliveredAt(Instant.parse("2026-12-03T12:00:00Z"))
                .items(new ArrayList<>(List.of(item)))
                .user(User.builder().email("secret@example.test").username("secretuser").build())
                .address(Address.builder()
                        .fullName("Secret Name")
                        .phone("+201000000000")
                        .street("Secret Street")
                        .city("Cairo")
                        .country("Egypt")
                        .build())
                .build();
    }
}
