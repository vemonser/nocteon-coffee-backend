package com.nocteon.nocteon_api.codsettlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.address.entity.Address;
import com.nocteon.nocteon_api.address.repository.AddressRepository;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.payment.enums.PaymentMethod;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.support.TestJwtKeys;

@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class CodSettlementIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserRepository userRepository;
    @Autowired private AddressRepository addressRepository;
    @Autowired private OrderRepository orderRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private String suffix;
    private User admin;
    private User customer;
    private Address address;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        admin = userRepository.save(User.builder()
                .username("cod-admin-" + suffix)
                .email("cod-admin-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("ADMIN")
                .enabled(true)
                .isActive(true)
                .build());
        customer = userRepository.save(User.builder()
                .username("cod-customer-" + suffix)
                .email("cod-customer-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());
        address = addressRepository.save(Address.builder()
                .user(customer)
                .fullName("COD Customer")
                .phone("+201000000000")
                .street("12 Nile Street")
                .city("Cairo")
                .country("Egypt")
                .postalCode("11511")
                .isDefault(true)
                .build());
    }

    @AfterEach
    void cleanUp() {
        String referencePattern = "COD-" + suffix + "%";
        jdbcTemplate.update("""
                DELETE FROM cod_settlement_items WHERE batch_id IN
                (SELECT id FROM cod_settlement_batches WHERE reference LIKE ?)
                """, referencePattern);
        jdbcTemplate.update("DELETE FROM cod_settlement_batches WHERE reference LIKE ?", referencePattern);
        jdbcTemplate.update("DELETE FROM audit_logs WHERE entity_type = 'CodSettlementBatch' AND entity_slug LIKE ?",
                referencePattern);
        jdbcTemplate.update("DELETE FROM audit_logs WHERE entity_type = 'Order' AND entity_id IN "
                + "(SELECT id FROM orders WHERE user_id = ?)", customer.getId());
        jdbcTemplate.update("DELETE FROM orders WHERE user_id = ?", customer.getId());
        jdbcTemplate.update("DELETE FROM addresses WHERE user_id = ?", customer.getId());
        jdbcTemplate.update("DELETE FROM users WHERE id IN (?, ?)", admin.getId(), customer.getId());
    }

    @Test
    void createsDiscrepancyBatchWithOnlyUnassignedDeliveredCodOrdersAndResolvesIt() throws Exception {
        Instant now = Instant.now();
        Instant periodStart = now.minusSeconds(3 * 3600);
        Instant periodEnd = now.plusSeconds(60);

        Order first = saveOrder("COD-" + suffix + "-A", OrderStatus.DELIVERED, PaymentStatus.PAID,
                PaymentMethod.CASH_ON_DELIVERY, "100.00", now.minusSeconds(2 * 3600));
        Order second = saveOrder("COD-" + suffix + "-B", OrderStatus.DELIVERED, PaymentStatus.PAID,
                PaymentMethod.CASH_ON_DELIVERY, "150.00", now.minusSeconds(3600));
        // Not eligible: still pending, outside the period, or online.
        saveOrder("COD-" + suffix + "-PENDING", OrderStatus.PENDING, PaymentStatus.PENDING,
                PaymentMethod.CASH_ON_DELIVERY, "500.00", null);
        saveOrder("COD-" + suffix + "-OLD", OrderStatus.DELIVERED, PaymentStatus.PAID,
                PaymentMethod.CASH_ON_DELIVERY, "400.00", now.minusSeconds(5 * 3600));
        saveOrder("COD-" + suffix + "-ONLINE", OrderStatus.DELIVERED, PaymentStatus.PAID,
                PaymentMethod.ONLINE, "300.00", now.minusSeconds(1800));

        String body = """
                {
                  "courier": "Bosta",
                  "reference": "COD-%s-1",
                  "periodStart": "%s",
                  "periodEnd": "%s",
                  "collectedAmount": 240.00,
                  "courierFee": 15.00,
                  "notes": "Friday cash envelope"
                }
                """.formatted(suffix, periodStart, periodEnd);

        MvcResult created = mockMvc.perform(post("/api/dashboard/cod-settlements")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.courier").value("Bosta"))
                .andExpect(jsonPath("$.data.reference").value("COD-" + suffix + "-1"))
                .andExpect(jsonPath("$.data.expectedAmount").value(250.00))
                .andExpect(jsonPath("$.data.collectedAmount").value(240.00))
                .andExpect(jsonPath("$.data.courierFee").value(15.00))
                .andExpect(jsonPath("$.data.differenceAmount").value(-10.00))
                .andExpect(jsonPath("$.data.status").value("DISCREPANCY"))
                .andExpect(jsonPath("$.data.orderCount").value(2))
                .andExpect(jsonPath("$.data.orders.length()").value(2))
                .andExpect(jsonPath("$.data.createdBy").value(admin.getEmail()))
                .andReturn();
        JsonNode createdData = objectMapper.readTree(created.getResponse().getContentAsString()).path("data");
        long batchId = createdData.path("id").asLong();
        assertThat(createdData.path("orders").get(0).path("orderId").asLong()).isEqualTo(first.getId());
        assertThat(createdData.path("orders").get(1).path("orderId").asLong()).isEqualTo(second.getId());

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from cod_settlement_items where batch_id = ?", Integer.class, batchId))
                .isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from audit_logs where action = 'COD_SETTLEMENT_CREATED' and entity_slug = ?",
                Integer.class, "COD-" + suffix + "-1"))
                .isEqualTo(1);

        // The same orders cannot be swept into a second batch.
        String overlapping = """
                {
                  "courier": "Bosta",
                  "reference": "COD-%s-2",
                  "periodStart": "%s",
                  "periodEnd": "%s",
                  "collectedAmount": 250.00,
                  "courierFee": 0.00
                }
                """.formatted(suffix, periodStart, periodEnd);
        mockMvc.perform(post("/api/dashboard/cod-settlements")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(overlapping))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_ELIGIBLE_COD_ORDERS"));

        // Duplicate reference is refused before selecting any orders.
        mockMvc.perform(post("/api/dashboard/cod-settlements")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE_SETTLEMENT_REFERENCE"));

        // A new delivered COD order can be matched exactly by a later batch.
        Order third = saveOrder("COD-" + suffix + "-C", OrderStatus.DELIVERED, PaymentStatus.PAID,
                PaymentMethod.CASH_ON_DELIVERY, "75.00", now.plusSeconds(1));
        String matchedBody = """
                {
                  "courier": "Aramex",
                  "reference": "COD-%s-3",
                  "periodStart": "%s",
                  "periodEnd": "%s",
                  "collectedAmount": 75.00,
                  "courierFee": 5.00
                }
                """.formatted(suffix, periodStart, periodEnd.plusSeconds(120));
        MvcResult matched = mockMvc.perform(post("/api/dashboard/cod-settlements")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(matchedBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.expectedAmount").value(75.00))
                .andExpect(jsonPath("$.data.differenceAmount").value(0.00))
                .andExpect(jsonPath("$.data.status").value("MATCHED"))
                .andExpect(jsonPath("$.data.orderCount").value(1))
                .andReturn();
        long matchedId = objectMapper.readTree(matched.getResponse().getContentAsString())
                .path("data").path("id").asLong();
        assertThat(third.getId()).isNotNull();

        mockMvc.perform(post("/api/dashboard/cod-settlements/{id}/resolve", matchedId)
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolutionNote\":\"Nothing to resolve\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SETTLEMENT_NOT_RESOLVABLE"));

        mockMvc.perform(post("/api/dashboard/cod-settlements/{id}/resolve", batchId)
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolutionNote\":\"Courier shortage deducted from next payout\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RESOLVED"))
                .andExpect(jsonPath("$.data.resolutionNote")
                        .value("Courier shortage deducted from next payout"))
                .andExpect(jsonPath("$.data.resolvedBy").value(admin.getEmail()));

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from audit_logs where action = 'COD_SETTLEMENT_RESOLVED' and entity_id = ?",
                Integer.class, batchId))
                .isEqualTo(1);

        mockMvc.perform(get("/api/dashboard/cod-settlements/{id}", batchId)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RESOLVED"))
                .andExpect(jsonPath("$.data.orders.length()").value(2));

        mockMvc.perform(get("/api/dashboard/cod-settlements")
                        .param("page", "0")
                        .param("size", "10")
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(greaterThanOrEqualTo(2)));

        mockMvc.perform(get("/api/dashboard/cod-settlements/{id}", batchId)
                        .with(user(UserPrincipal.create(customer))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/dashboard/cod-settlements/{id}", batchId)
                        .with(user("moderator").authorities(
                                new SimpleGrantedAuthority("dashboard:read"),
                                new SimpleGrantedAuthority("order:read"),
                                new SimpleGrantedAuthority("audit:read"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/dashboard/cod-settlements/{id}", batchId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void invalidPeriodAndMissingBatchReturnStructuredErrors() throws Exception {
        String body = """
                {
                  "courier": "Bosta",
                  "reference": "COD-%s-bad",
                  "periodStart": "2026-12-20T10:00:00Z",
                  "periodEnd": "2026-12-20T09:00:00Z",
                  "collectedAmount": 100.00,
                  "courierFee": 0.00
                }
                """.formatted(suffix);
        mockMvc.perform(post("/api/dashboard/cod-settlements")
                        .with(user(UserPrincipal.create(admin)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SETTLEMENT_PERIOD"));

        mockMvc.perform(get("/api/dashboard/cod-settlements/{id}", 99999999L)
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COD_SETTLEMENT_NOT_FOUND"));
    }

    private Order saveOrder(String orderNumber, OrderStatus status, PaymentStatus paymentStatus,
            PaymentMethod method, String total, Instant deliveredAt) {
        return orderRepository.save(Order.builder()
                .orderNumber(orderNumber + "-" + suffix)
                .user(customer)
                .address(address)
                .status(status)
                .paymentStatus(paymentStatus)
                .paymentMethod(method)
                .totalAmount(new BigDecimal(total))
                .shippingCost(new BigDecimal("30.00"))
                .deliveredAt(deliveredAt)
                .build());
    }
}
