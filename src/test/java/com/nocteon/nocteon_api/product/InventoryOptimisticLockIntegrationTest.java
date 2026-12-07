package com.nocteon.nocteon_api.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.category.entity.Category;
import com.nocteon.nocteon_api.category.repository.CategoryRepository;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductTranslation;
import com.nocteon.nocteon_api.product.entity.ProductVariant;
import com.nocteon.nocteon_api.product.enums.ProductType;
import com.nocteon.nocteon_api.product.repository.ProductRepository;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.support.TestJwtKeys;

/**
 * BLA-021: absolute stock edits are protected by JPA optimistic locking, and
 * the database refuses a negative shelf.
 *
 * <p>{@code ProductVariant} imported {@code org.springframework.data.annotation.Version},
 * which Hibernate ignores: two admins editing the same variant both read 10,
 * both wrote an absolute value, and the second silently overwrote the first.
 * The entity now uses {@code jakarta.persistence.Version}, so the second
 * {@code UPDATE ... WHERE version = ?} matches no row and fails with an
 * optimistic-lock error (409), or the two edits compose when the second reads
 * the first one's committed row.
 *
 * <p>Three things are proved here:
 *
 * <ul>
 *   <li>two concurrent HTTP edits of one variant never produce a silent lost
 *       update: the final stock is always 10 plus the delta of the requests
 *       that succeeded, and at least one pair is refused with 409;</li>
 *   <li>a stale entity write deterministically throws an optimistic-lock
 *       failure (the version predicate, not timing);</li>
 *   <li>the V24 CHECK constraints refuse a negative stock, a negative
 *       reservation and a reservation above the shelf.</li>
 * </ul>
 *
 * <p>The class is deliberately NOT {@code @Transactional}: the HTTP edits must
 * commit in their own transactions, and the stale-write test needs two real
 * ones. Every row is removed in {@link #cleanUp()}.
 */
@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class InventoryOptimisticLockIntegrationTest {

    private static final String PATH = "/api/dashboard/products/variants/%d/stock-adjustment";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private CategoryRepository categoryRepository;
    @Autowired
    private ProductRepository productRepository;
    @Autowired
    private ProductVariantRepository variantRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    private String suffix;
    private User admin;
    private Category category;
    private Product product;
    private ProductVariant variant;
    private UserPrincipal principal;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);

        admin = userRepository.save(User.builder()
                .username("stock-admin-" + suffix)
                .email("stock-admin-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("ADMIN")
                .enabled(true)
                .build());
        principal = UserPrincipal.create(userRepository.findById(admin.getId()).orElseThrow());

        category = categoryRepository.save(
                Category.builder().slug("stock-cat-" + suffix).isActive(true).build());
        product = Product.builder()
                .slug("stock-product-" + suffix)
                .category(category)
                .productType(ProductType.COFFEE)
                .isActive(true)
                .build();
        product.getTranslations().add(ProductTranslation.builder()
                .product(product).language("en").name("Stock " + suffix).build());
        product = productRepository.save(product);

        variant = variantRepository.save(ProductVariant.builder()
                .product(product)
                .sku("STOCK-" + suffix)
                .price(new BigDecimal("650.00"))
                .stockQuantity(10)
                .reorderThreshold(1)
                .isActive(true)
                .version(0L)
                .build());
    }

    @AfterEach
    void cleanUp() {
        if (variant != null) {
            jdbcTemplate.update("delete from inventory_movements where variant_id = ?", variant.getId());
            jdbcTemplate.update(
                    "delete from audit_logs where entity_type = 'ProductVariant' and entity_id = ?",
                    variant.getId());
            jdbcTemplate.update("delete from product_variants where id = ?", variant.getId());
        }
        if (product != null) {
            jdbcTemplate.update("delete from product_translations where product_id = ?", product.getId());
            jdbcTemplate.update("delete from products where id = ?", product.getId());
        }
        if (category != null) {
            jdbcTemplate.update("delete from categories where id = ?", category.getId());
        }
        if (admin != null) {
            jdbcTemplate.update("delete from users where id = ?", admin.getId());
        }
    }

    // ─── the concurrent absolute edits ───────────────────────────────────

    @Test
    void concurrentAbsoluteEditsNeverSilentlyOverwriteEachOther() throws Exception {
        int rounds = 5;
        int conflicts = 0;

        for (int round = 0; round < rounds; round++) {
            resetStock(10);
            long movementMark = lastMovementId();

            List<Answer> answers = editConcurrently(-2, -4);

            assertThat(answers).allSatisfy(answer -> assertThat(answer.status())
                    .as("a stock edit answers 200 or 409, never a 500")
                    .isIn(200, 409));

            int successDelta = answers.stream()
                    .filter(answer -> answer.status() == 200)
                    .mapToInt(Answer::delta)
                    .sum();
            int finalStock = stockOf();

            assertThat(finalStock)
                    .as("round %d: the shelf is 10 plus what the successful edits did; "
                            + "a 6 or 8 with two 200s would be a lost update", round)
                    .isEqualTo(10 + successDelta);

            int ledgerDelta = movementDeltaSince(movementMark);
            System.out.printf("CONCURRENCY stock round=%d answers=%s finalStock=%d ledgerDelta=%d%n",
                    round,
                    answers.stream().map(answer -> answer.delta() + ":" + answer.status()).toList(),
                    finalStock, ledgerDelta);

            assertThat(ledgerDelta)
                    .as("round %d: the movement ledger agrees with the final stock", round)
                    .isEqualTo(finalStock - 10);

            if (answers.stream().anyMatch(answer -> answer.status() == 409)) {
                conflicts++;
            }
        }

        assertThat(conflicts)
                .as("the optimistic lock must reject a stale write at least once in %d rounds", rounds)
                .isPositive();
    }

    /** The deltas, fired together, with the status each answer carried. */
    private List<Answer> editConcurrently(int firstDelta, int secondDelta) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Callable<Answer>> tasks = List.of(
                    () -> adjust(firstDelta, start),
                    () -> adjust(secondDelta, start));

            List<Future<Answer>> futures = new ArrayList<>();
            for (Callable<Answer> task : tasks) {
                futures.add(pool.submit(task));
            }
            start.countDown();

            List<Answer> answers = new ArrayList<>();
            for (Future<Answer> future : futures) {
                answers.add(future.get(60, TimeUnit.SECONDS));
            }
            return answers;
        } finally {
            pool.shutdownNow();
        }
    }

    private Answer adjust(int delta, CountDownLatch start) throws Exception {
        start.await();
        int status = mockMvc.perform(post(String.format(PATH, variant.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"delta\":" + delta + ",\"reason\":\"race\"}")
                        .with(user(principal)))
                .andReturn()
                .getResponse()
                .getStatus();
        return new Answer(delta, status);
    }

    private record Answer(int delta, int status) {
    }

    // ─── the version predicate, deterministically ────────────────────────

    /**
     * Two real transactions load the same row. The first commits 8; the second
     * — holding the version it read before that commit — must fail when it
     * flushes 6. This removes the timing from the proof: the write is stale by
     * construction, and the optimistic lock is the only thing that can catch it.
     */
    @Test
    void aStaleEntityWriteFailsInsteadOfOverwriting() throws Exception {
        resetStock(10);
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        CountDownLatch loaded = new CountDownLatch(1);
        CountDownLatch committed = new CountDownLatch(1);
        try {
            Future<?> staleWriter = pool.submit(() -> template.executeWithoutResult(status -> {
                ProductVariant stale = variantRepository.findById(variant.getId()).orElseThrow();
                loaded.countDown();
                try {
                    committed.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                stale.setStockQuantity(6);
                variantRepository.saveAndFlush(stale);
            }));

            assertThat(loaded.await(30, TimeUnit.SECONDS)).isTrue();

            template.executeWithoutResult(status -> {
                ProductVariant fresh = variantRepository.findById(variant.getId()).orElseThrow();
                fresh.setStockQuantity(8);
                variantRepository.saveAndFlush(fresh);
            });
            committed.countDown();

            assertThatThrownBy(() -> staleWriter.get(30, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(OptimisticLockingFailureException.class);
        } finally {
            committed.countDown();
            pool.shutdownNow();
        }

        assertThat(stockOf())
                .as("the committed edit survives; the stale 6 never lands")
                .isEqualTo(8);
        System.out.printf("STALE WRITE rejected; final stock=%d%n", stockOf());
    }

    // ─── the database CHECKs ─────────────────────────────────────────────

    @Test
    void theDatabaseRefusesANegativeShelf() {
        resetStock(10);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "update product_variants set stock_quantity = -1 where id = ?", variant.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(stockOf()).isEqualTo(10);
    }

    @Test
    void theDatabaseRefusesANegativeReservation() {
        resetStock(10);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "update product_variants set reserved_quantity = -1 where id = ?", variant.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(stockOf()).isEqualTo(10);
    }

    @Test
    void theDatabaseRefusesReservingMoreThanTheShelfHolds() {
        resetStock(10);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "update product_variants set reserved_quantity = stock_quantity + 1 where id = ?",
                variant.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(stockOf()).isEqualTo(10);
    }

    // ─── reads ───────────────────────────────────────────────────────────

    private void resetStock(int stock) {
        jdbcTemplate.update(
                "update product_variants set stock_quantity = ?, reserved_quantity = 0 where id = ?",
                stock, variant.getId());
    }

    private int stockOf() {
        return variantRepository.findStockById(variant.getId());
    }

    private long lastMovementId() {
        Long id = jdbcTemplate.queryForObject(
                "select coalesce(max(id), 0) from inventory_movements where variant_id = ?",
                Long.class, variant.getId());
        return id == null ? 0 : id;
    }

    private int movementDeltaSince(long movementId) {
        Integer delta = jdbcTemplate.queryForObject(
                "select coalesce(sum(delta), 0) from inventory_movements "
                        + "where variant_id = ? and id > ?",
                Integer.class, variant.getId(), movementId);
        return delta == null ? 0 : delta;
    }
}
