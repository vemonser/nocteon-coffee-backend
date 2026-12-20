package com.nocteon.nocteon_api.ai.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.ai.service.AiChatFunctions;
import com.nocteon.nocteon_api.ai.service.AiTurnContext;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.cart.proposal.CartProposalResponse;
import com.nocteon.nocteon_api.cart.proposal.CartProposalService;
import com.nocteon.nocteon_api.cart.proposal.CartProposalStore;
import com.nocteon.nocteon_api.cart.proposal.PendingCartProposal;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductVariant;
import com.nocteon.nocteon_api.product.repository.ProductRepository;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.support.TestJwtKeys;

@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class AiCartConfirmationIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserRepository userRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private CartProposalService cartProposalService;
    @Autowired private CartProposalStore cartProposalStore;
    @Autowired private AiChatFunctions aiChatFunctions;
    @Autowired private StringRedisTemplate redisTemplate;

    private String suffix;
    private User customerA;
    private User customerB;
    private ProductVariant variant;
    private final List<String> proposalIds = new ArrayList<>();

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        customerA = customer("a");
        customerB = customer("b");
        Product product = productRepository.findBySlug("brazil-mogiana").orElseThrow();
        variant = variantRepository.findByProductId(product.getId()).stream()
                .filter(v -> v.isActive() && v.getAvailableStock() >= 2)
                .findFirst()
                .orElseThrow();
    }

    @AfterEach
    void tearDown() {
        for (String proposalId : proposalIds) {
            redisTemplate.delete("ai:cart:proposal:" + proposalId);
        }
        for (User customer : List.of(customerA, customerB)) {
            if (customer == null || customer.getId() == null) continue;
            jdbcTemplate.update("DELETE FROM cart_items WHERE cart_id IN "
                    + "(SELECT id FROM carts WHERE user_id = ?)", customer.getId());
            jdbcTemplate.update("DELETE FROM carts WHERE user_id = ?", customer.getId());
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", customer.getId());
        }
    }

    private User customer(String label) {
        return userRepository.save(User.builder()
                .username("ai-cart-" + label + "-" + suffix)
                .email("ai-cart-" + label + "-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());
    }

    private String selectionForVariant() {
        List<String> values = jdbcTemplate.queryForList("""
                SELECT ov.slug
                FROM variant_option_values vov
                JOIN product_option_values ov ON ov.id = vov.option_value_id
                WHERE vov.variant_id = ?
                ORDER BY ov.sort_order
                LIMIT 1
                """, String.class, variant.getId());
        return values.isEmpty() ? String.valueOf(variant.getId()) : values.get(0);
    }

    private CartProposalResponse createProposal(String sessionId, UserPrincipal principal) {
        CartProposalResponse proposal = cartProposalService.propose(
                variant.getId(), 1,
                new AiTurnContext(sessionId, UUID.randomUUID().toString(), principal, "en"),
                selectionForVariant());
        proposalIds.add(proposal.getProposalId());
        return proposal;
    }

    private static String decisionJson(String sessionId, String proposalId) {
        return "{\"sessionId\":\"" + sessionId + "\",\"proposalId\":\"" + proposalId + "\"}";
    }

    private int cartQuantity(User user) {
        Integer quantity = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(ci.quantity), 0)
                FROM cart_items ci JOIN carts c ON c.id = ci.cart_id
                WHERE c.user_id = ? AND ci.product_variant_id = ?
                """, Integer.class, user.getId(), variant.getId());
        return quantity == null ? 0 : quantity;
    }

    @Test
    void guestConfirmReturnsGuestLocalActionOnceAndWritesNoCart() throws Exception {
        String sessionId = "guest-session-" + suffix;
        CartProposalResponse proposal = createProposal(sessionId, null);
        Integer itemsBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM cart_items WHERE product_variant_id = ?", Integer.class, variant.getId());

        mockMvc.perform(post("/api/ai/chat/cart/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionJson(sessionId, proposal.getProposalId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.channel").value("GUEST_LOCAL"))
                .andExpect(jsonPath("$.data.action.variantId").value(variant.getId()));

        mockMvc.perform(post("/api/ai/chat/cart/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionJson(sessionId, proposal.getProposalId())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CART_PROPOSAL_NOT_FOUND"));

        Integer itemsAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM cart_items WHERE product_variant_id = ?", Integer.class, variant.getId());
        assertThat(itemsAfter).isEqualTo(itemsBefore);
    }

    @Test
    void authenticatedConfirmAddsToServerCartAndReturnsSummary() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerA);
        String sessionId = "auth-session-" + suffix;
        CartProposalResponse proposal = createProposal(sessionId, principal);

        mockMvc.perform(post("/api/ai/chat/cart/confirm")
                        .with(user(principal))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionJson(sessionId, proposal.getProposalId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.channel").value("SERVER_CART"))
                .andExpect(jsonPath("$.data.action.variantId").value(variant.getId()))
                .andExpect(jsonPath("$.data.cartItemCount").value(1))
                .andExpect(jsonPath("$.data.cartTotal").isNumber());

        assertThat(cartQuantity(customerA)).isEqualTo(1);
    }

    @Test
    void confirmRejectsWrongSessionOrAnotherUserWithoutMutatingCart() throws Exception {
        UserPrincipal principalA = UserPrincipal.create(customerA);
        UserPrincipal principalB = UserPrincipal.create(customerB);
        String sessionId = "session-a-" + suffix;
        CartProposalResponse first = createProposal(sessionId, principalA);

        mockMvc.perform(post("/api/ai/chat/cart/confirm")
                        .with(user(principalA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionJson("wrong-session", first.getProposalId())))
                .andExpect(status().isNotFound());
        assertThat(cartQuantity(customerA)).isZero();

        CartProposalResponse second = createProposal(sessionId, principalA);
        mockMvc.perform(post("/api/ai/chat/cart/confirm")
                        .with(user(principalB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionJson(sessionId, second.getProposalId())))
                .andExpect(status().isNotFound());
        assertThat(cartQuantity(customerA)).isZero();
        assertThat(cartQuantity(customerB)).isZero();
    }

    @Test
    void cancelDeletesProposalAndSubsequentConfirmFails() throws Exception {
        String sessionId = "cancel-session-" + suffix;
        CartProposalResponse proposal = createProposal(sessionId, null);

        mockMvc.perform(post("/api/ai/chat/cart/cancel")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionJson(sessionId, proposal.getProposalId())))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/ai/chat/cart/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionJson(sessionId, proposal.getProposalId())))
                .andExpect(status().isNotFound());
    }

    @Test
    void concurrentConfirmAddsItemOnlyOnce() throws Exception {
        UserPrincipal principal = UserPrincipal.create(customerA);
        String sessionId = "race-session-" + suffix;
        CartProposalResponse proposal = createProposal(sessionId, principal);
        String body = decisionJson(sessionId, proposal.getProposalId());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<Integer> call = () -> {
                start.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/ai/chat/cart/confirm")
                                .with(user(principal))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn().getResponse().getStatus();
            };
            Future<Integer> one = pool.submit(call);
            Future<Integer> two = pool.submit(call);
            start.countDown();
            List<Integer> statuses = List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(200, 404);
        } finally {
            pool.shutdownNow();
        }
        assertThat(cartQuantity(customerA)).isEqualTo(1);
    }

    @Test
    void expiredProposalCannotBeConfirmed() throws Exception {
        String sessionId = "expired-session-" + suffix;
        String proposalId = "expired-" + suffix;
        PendingCartProposal expired = new PendingCartProposal(
                proposalId, sessionId, null, "turn-1", variant.getId(), 1,
                "brazil-mogiana", "Brazil Mogiana", "Standard",
                variant.getPrice(), variant.getPrice(), Instant.now().minusSeconds(60));
        proposalIds.add(proposalId);
        cartProposalStore.save(expired);

        mockMvc.perform(post("/api/ai/chat/cart/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(decisionJson(sessionId, proposalId)))
                .andExpect(status().isNotFound());
    }

    @Test
    void typedConfirmationInLaterTurnResolvesLatestPendingProposal() {
        UserPrincipal principal = UserPrincipal.create(customerA);
        String sessionId = "typed-session-" + suffix;
        CartProposalResponse proposal = cartProposalService.propose(
                variant.getId(), 1,
                new AiTurnContext(sessionId, "turn-1", principal, "en"),
                selectionForVariant());
        proposalIds.add(proposal.getProposalId());

        AiChatFunctions turn = aiChatFunctions.newTurn(
                new AiTurnContext(sessionId, "turn-2", principal, "en"));
        String result = turn.confirmCartProposal(null);

        assertThat(result.toLowerCase()).contains("confirmed");
        assertThat(turn.confirmations()).hasSize(1);
        assertThat(turn.confirmations().get(0).getChannel().name()).isEqualTo("SERVER_CART");
        assertThat(cartQuantity(customerA)).isEqualTo(1);
    }

    @Test
    void typedConfirmationInSameTurnIsRejectedWithoutCartMutation() {
        UserPrincipal principal = UserPrincipal.create(customerA);
        String sessionId = "same-turn-session-" + suffix;
        CartProposalResponse proposal = cartProposalService.propose(
                variant.getId(), 1,
                new AiTurnContext(sessionId, "turn-same", principal, "en"),
                selectionForVariant());
        proposalIds.add(proposal.getProposalId());

        AiChatFunctions turn = aiChatFunctions.newTurn(
                new AiTurnContext(sessionId, "turn-same", principal, "en"));
        String result = turn.confirmCartProposal(null);

        assertThat(result.toLowerCase()).contains("no longer available");
        assertThat(turn.confirmations()).isEmpty();
        assertThat(cartQuantity(customerA)).isZero();
    }

    @Test
    void decisionRequestValidationRejectsBlankFields() throws Exception {
        mockMvc.perform(post("/api/ai/chat/cart/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"\",\"proposalId\":\"\"}"))
                .andExpect(status().isBadRequest());
    }
}
