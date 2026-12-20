package com.nocteon.nocteon_api.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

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
import com.nocteon.nocteon_api.payment.dto.request.PaymobOrderObj;
import com.nocteon.nocteon_api.payment.dto.request.PaymobTransactionObj;
import com.nocteon.nocteon_api.payment.entity.Payment;
import com.nocteon.nocteon_api.payment.enums.PaymentMethod;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.payment.exception.PaymentGatewayException;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;
import com.nocteon.nocteon_api.payment.service.PaymentService;
import com.nocteon.nocteon_api.support.TestJwtKeys;

@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class PaymentReconciliationIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserRepository userRepository;
    @Autowired private AddressRepository addressRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private PaymentRepository paymentRepository;

    @MockitoSpyBean
    private PaymentService paymentService;

    private String suffix;
    private User admin;
    private User customer;
    private Address address;
    private Order order;
    private Payment payment;
    private String providerOrderId;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
        registry.add("application.paymob.reconcile-grace-minutes", () -> "0");
        registry.add("application.paymob.reconcile-batch-size", () -> "200");
        registry.add("application.paymob.reconcile-enabled", () -> "false");
    }

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        admin = userRepository.save(User.builder()
                .username("recon-admin-" + suffix)
                .email("recon-admin-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("ADMIN")
                .enabled(true)
                .isActive(true)
                .build());
        customer = userRepository.save(User.builder()
                .username("recon-customer-" + suffix)
                .email("recon-customer-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());
        address = addressRepository.save(Address.builder()
                .user(customer)
                .fullName("Recon Buyer")
                .phone("+201000000000")
                .street("12 Nile Street")
                .city("Cairo")
                .country("Egypt")
                .postalCode("11511")
                .isDefault(true)
                .build());
        order = orderRepository.save(Order.builder()
                .orderNumber("RECON-" + suffix)
                .user(customer)
                .address(address)
                .status(OrderStatus.PENDING)
                .paymentStatus(PaymentStatus.PENDING)
                .paymentMethod(PaymentMethod.ONLINE)
                .totalAmount(new BigDecimal("150.00"))
                .shippingCost(new BigDecimal("30.00"))
                .build());
        providerOrderId = String.valueOf(920_000_000L + order.getId());
        payment = paymentRepository.save(Payment.builder()
                .order(order)
                .attemptNumber(1)
                .amount(new BigDecimal("150.00"))
                .currency("EGP")
                .status(PaymentStatus.PENDING)
                .providerOrderId(providerOrderId)
                .build());
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("delete from system_alerts where type = 'PAYMENT_RECONCILIATION_ERROR' "
                + "and context like ?", "%\"paymentId\":" + payment.getId() + "%");
        jdbcTemplate.update("delete from email_log where related_entity_type = 'ORDER' and related_entity_id = ?",
                order.getId());
        jdbcTemplate.update("delete from notifications where entity_type = 'order' and entity_id = ?",
                order.getId());
        jdbcTemplate.update("delete from audit_logs where entity_type = 'Order' and entity_id = ?",
                order.getId());
        jdbcTemplate.update("delete from order_status_history where order_id = ?", order.getId());
        jdbcTemplate.update("delete from payments where order_id = ?", order.getId());
        jdbcTemplate.update("delete from orders where id = ?", order.getId());
        jdbcTemplate.update("delete from addresses where user_id = ?", customer.getId());
        jdbcTemplate.update("delete from users where id in (?, ?)", admin.getId(), customer.getId());
    }

    @Test
    void reconciliationAppliesAnInquiredSuccessfulPaymentWithItsOwnHistoryActor() throws Exception {
        PaymobTransactionObj txn = successTxn();
        doAnswer(invocation -> providerOrderId.equals(invocation.getArgument(0))
                ? Optional.of(txn)
                : Optional.empty())
                .when(paymentService).inquireTransaction(anyString());

        mockMvc.perform(post("/api/dashboard/payments/reconcile")
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paid").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.errors").value(0));

        Order savedOrder = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(savedOrder.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(savedOrder.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.PAID);
        assertThat(jdbcTemplate.queryForObject(
                "select changed_by from order_status_history where order_id = ? and to_status = 'CONFIRMED'",
                String.class, order.getId()))
                .isEqualTo("system:payment-reconciliation");
        assertThat(jdbcTemplate.queryForObject(
                "select note from order_status_history where order_id = ? and to_status = 'CONFIRMED'",
                String.class, order.getId()))
                .contains("reconciled");
    }

    @Test
    void inquiryGatewayFailureIsReportedAsErrorAndRaisesAnAlertButRequestSucceeds() throws Exception {
        doAnswer(invocation -> {
            if (providerOrderId.equals(invocation.getArgument(0))) {
                throw new PaymentGatewayException("gateway down");
            }
            return Optional.empty();
        }).when(paymentService).inquireTransaction(anyString());

        mockMvc.perform(post("/api/dashboard/payments/reconcile")
                        .with(user(UserPrincipal.create(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.errors").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));

        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.PENDING);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from system_alerts where type = 'PAYMENT_RECONCILIATION_ERROR' and context like ?",
                Integer.class, "%\"paymentId\":" + payment.getId() + "%"))
                .isEqualTo(1);
    }

    @Test
    void reconciliationEndpointIsFinanceOnly() throws Exception {
        mockMvc.perform(post("/api/dashboard/payments/reconcile")
                        .with(user(UserPrincipal.create(customer))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/dashboard/payments/reconcile")
                        .with(user("moderator").authorities(
                                new SimpleGrantedAuthority("dashboard:read"),
                                new SimpleGrantedAuthority("order:update"),
                                new SimpleGrantedAuthority("audit:read"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/dashboard/payments/reconcile"))
                .andExpect(status().isUnauthorized());
    }

    private PaymobTransactionObj successTxn() {
        PaymobTransactionObj txn = new PaymobTransactionObj();
        txn.setId(990555L);
        txn.setSuccess(true);
        txn.setAmountCents(15_000L);
        txn.setPending(false);
        PaymobOrderObj paymobOrder = new PaymobOrderObj();
        paymobOrder.setId(Long.parseLong(providerOrderId));
        txn.setOrder(paymobOrder);
        return txn;
    }
}
