package com.nocteon.nocteon_api.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.address.entity.Address;
import com.nocteon.nocteon_api.address.repository.AddressRepository;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.order.service.CustomerOrderLookup;
import com.nocteon.nocteon_api.payment.enums.PaymentMethod;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.support.TestJwtKeys;

@SpringBootTest(
        classes = NocteonApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CustomerOrderLookupIntegrationTest {

    @Autowired private CustomerOrderLookup lookup;
    @Autowired private UserRepository userRepository;
    @Autowired private AddressRepository addressRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private String suffix;
    private User owner;
    private User other;
    private Address ownerAddress;
    private Address otherAddress;
    private Order order;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        owner = customer("owner");
        other = customer("other");
        ownerAddress = address(owner);
        otherAddress = address(other);
        order = orderRepository.save(Order.builder()
                .orderNumber("AI-ORD-" + suffix)
                .user(owner)
                .address(ownerAddress)
                .status(OrderStatus.SHIPPED)
                .paymentStatus(PaymentStatus.PAID)
                .paymentMethod(PaymentMethod.ONLINE)
                .totalAmount(new BigDecimal("500.00"))
                .shippingCost(new BigDecimal("50.00"))
                .carrier("Bosta")
                .trackingNumber("TRK-" + suffix)
                .build());
    }

    @AfterEach
    void cleanUp() {
        if (order != null) {
            jdbcTemplate.update("DELETE FROM audit_logs WHERE entity_type = 'Order' AND entity_id = ?", order.getId());
            jdbcTemplate.update("DELETE FROM orders WHERE id = ?", order.getId());
        }
        if (ownerAddress != null) addressRepository.deleteById(ownerAddress.getId());
        if (otherAddress != null) addressRepository.deleteById(otherAddress.getId());
        if (owner != null) userRepository.deleteById(owner.getId());
        if (other != null) userRepository.deleteById(other.getId());
    }

    private User customer(String label) {
        return userRepository.save(User.builder()
                .username("ai-" + label + "-" + suffix)
                .email("ai-" + label + "-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());
    }

    private Address address(User user) {
        return addressRepository.save(Address.builder()
                .user(user)
                .fullName("AI Customer " + suffix)
                .phone("+201000000000")
                .street("Street " + suffix)
                .city("Cairo")
                .country("Egypt")
                .postalCode("11511")
                .isDefault(true)
                .build());
    }

    @Test
    void ownerFindsOwnOrderAndCannotSeeAnotherUsersOrder() {
        String orderNumber = "AI-ORD-" + suffix;

        String own = lookup.orderStatus(owner.getId(), orderNumber, "en");
        assertThat(own).contains(orderNumber).contains("SHIPPED").contains("PAID").contains("Bosta")
                .contains("TRK-" + suffix);

        assertThat(lookup.orderStatus(other.getId(), orderNumber, "en"))
                .isEqualTo("No order with that number was found for this customer.");

        assertThat(lookup.recentOrders(owner.getId(), 3, "en")).contains(orderNumber);
        assertThat(lookup.recentOrders(other.getId(), 3, "en")).doesNotContain(orderNumber);
    }
}
