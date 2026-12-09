package com.nocteon.nocteon_api.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.address.entity.Address;
import com.nocteon.nocteon_api.address.repository.AddressRepository;
import com.nocteon.nocteon_api.audit.service.AuditLogService;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.common.exception.BaseApiException;
import com.nocteon.nocteon_api.order.dto.request.CreateRefundRequest;
import com.nocteon.nocteon_api.order.dto.response.OrderRefundResponse;
import com.nocteon.nocteon_api.order.entity.Order;
import com.nocteon.nocteon_api.order.enums.OrderStatus;
import com.nocteon.nocteon_api.order.exception.InvalidRefundException;
import com.nocteon.nocteon_api.order.repository.OrderRefundRepository;
import com.nocteon.nocteon_api.order.repository.OrderRepository;
import com.nocteon.nocteon_api.order.service.OrderRefundService;
import com.nocteon.nocteon_api.payment.entity.Payment;
import com.nocteon.nocteon_api.payment.enums.PaymentStatus;
import com.nocteon.nocteon_api.payment.repository.PaymentRepository;
import com.nocteon.nocteon_api.payment.service.PaymentService;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * P0: two FULL refunds of the same order at the same moment.
 *
 * <p>The refund path is a read-then-write: it sums the refunds already
 * recorded, subtracts that from what was paid, and only then calls the
 * gateway. Without a lock two callers both read "nothing refunded yet", both
 * pass the check, and the customer is paid twice. The order row is the
 * serialisation point: the second caller waits on {@code findByIdForUpdate},
 * then reads the refund the first one committed and is refused.
 *
 * <p>Real database, no {@code @Transactional} on the class: each call commits
 * in its own transaction, and a test transaction would hide exactly the
 * interleaving under test.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
class OrderRefundConcurrencyIntegrationTest {

        private static final BigDecimal TOTAL = new BigDecimal("100.00");

        @Autowired
        private OrderRefundService orderRefundService;
        @Autowired
        private OrderRefundRepository refundRepository;
        @Autowired
        private JdbcTemplate jdbcTemplate;
        @Autowired
        private UserRepository userRepository;
        @Autowired
        private AddressRepository addressRepository;
        @Autowired
        private OrderRepository orderRepository;
        @Autowired
        private PaymentRepository paymentRepository;

        /** The gateway is an HTTP call to someone else's server; this test is about the row lock. */
        @MockitoBean
        private PaymentService paymentService;
        /** No SecurityContext in a plain thread; the audit row is not what this test proves. */
        @MockitoBean
        private AuditLogService auditLogService;

        @DynamicPropertySource
        static void jwtKeys(DynamicPropertyRegistry registry) {
                TestJwtKeys.register(registry);
        }

        private String suffix;
        private User customer;
        private Address address;
        private Order order;

        @BeforeEach
        void setUp() {
                suffix = UUID.randomUUID().toString().substring(0, 8);

                customer = userRepository.save(User.builder()
                                .username("refund-conc-" + suffix)
                                .email("refund-conc-" + suffix + "@example.test")
                                .password("x")
                                .provider(Provider.LOCAL)
                                .role("CUSTOMER")
                                .enabled(true)
                                .build());

                address = addressRepository.save(Address.builder()
                                .user(customer)
                                .fullName("Refund Fixture")
                                .phone("+201000000000")
                                .street("12 Nile Street")
                                .city("Cairo")
                                .country("Egypt")
                                .postalCode("11511")
                                .isDefault(true)
                                .build());

                order = orderRepository.save(Order.builder()
                                .orderNumber("ORD-REFUND-CONC-" + suffix)
                                .user(customer)
                                .address(address)
                                .status(OrderStatus.DELIVERED)
                                .paymentStatus(PaymentStatus.PAID)
                                .totalAmount(TOTAL)
                                .build());

                paymentRepository.save(Payment.builder()
                                .order(order)
                                .amount(TOTAL)
                                .currency("EGP")
                                .status(PaymentStatus.PAID)
                                .providerOrderId("prov-" + suffix)
                                .providerPaymentId("TXN-" + suffix)
                                .attemptNumber(1)
                                .build());
        }

        @AfterEach
        void cleanUp() {
                if (order != null) {
                        jdbcTemplate.update("delete from order_refunds where order_id = ?", order.getId());
                        jdbcTemplate.update("delete from payments where order_id = ?", order.getId());
                        jdbcTemplate.update("delete from orders where id = ?", order.getId());
                }
                if (address != null) {
                        jdbcTemplate.update("delete from addresses where id = ?", address.getId());
                }
                if (customer != null) {
                        jdbcTemplate.update("delete from users where id = ?", customer.getId());
                }
        }

        @Test
        void twoConcurrentFullRefundsProduceExactlyOneRow() throws Exception {
                when(paymentService.refund(any(), any())).thenReturn("gw-ref-1");

                Long orderId = order.getId();
                ExecutorService pool = Executors.newFixedThreadPool(2);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Object>> futures = new ArrayList<>();

                for (int i = 0; i < 2; i++) {
                        futures.add(pool.submit(() -> {
                                start.await();
                                try {
                                        return orderRefundService.refund(orderId, fullRefund(), "admin");
                                } catch (Throwable t) {
                                        return t;
                                }
                        }));
                }

                start.countDown();

                List<Object> outcomes = new ArrayList<>();
                for (Future<Object> future : futures) {
                        outcomes.add(future.get(30, TimeUnit.SECONDS));
                }
                pool.shutdown();
                assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

                List<OrderRefundResponse> successes = outcomes.stream()
                                .filter(OrderRefundResponse.class::isInstance)
                                .map(OrderRefundResponse.class::cast)
                                .toList();
                List<Throwable> failures = outcomes.stream()
                                .filter(Throwable.class::isInstance)
                                .map(Throwable.class::cast)
                                .toList();

                assertThat(successes).as("exactly one refund may win").hasSize(1);
                assertThat(failures).as("the loser is refused, not silently ignored").hasSize(1);
                assertThat(failures.get(0)).isInstanceOf(InvalidRefundException.class);
                assertThat(((BaseApiException) failures.get(0)).getMessageKey())
                                .isEqualTo("error.order.refundTooMuch");

                assertThat(refundRepository.findByOrderIdOrderByCreatedAtAsc(orderId))
                                .as("the money went back once, so there is one row")
                                .hasSize(1);
                assertThat(jdbcTemplate.queryForObject(
                                "select payment_status from orders where id = ?", String.class, orderId))
                                .isEqualTo("REFUNDED");
        }

        private static CreateRefundRequest fullRefund() {
                CreateRefundRequest request = new CreateRefundRequest();
                request.setAmount(TOTAL);
                request.setReason("Full refund, requested twice");
                return request;
        }
}
