package com.nocteon.nocteon_api.cart.proposal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import com.nocteon.nocteon_api.ai.service.AiTurnContext;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.cart.dto.request.CartItemRequest;
import com.nocteon.nocteon_api.cart.dto.response.CartResponse;
import com.nocteon.nocteon_api.cart.service.CartService;
import com.nocteon.nocteon_api.common.exception.notFound.ProductVariantNotFoundException;
import com.nocteon.nocteon_api.common.exception.product.InsufficientStockException;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductOption;
import com.nocteon.nocteon_api.product.entity.ProductOptionTranslation;
import com.nocteon.nocteon_api.product.entity.ProductOptionValue;
import com.nocteon.nocteon_api.product.entity.ProductOptionValueTranslation;
import com.nocteon.nocteon_api.product.entity.ProductTranslation;
import com.nocteon.nocteon_api.product.entity.ProductVariant;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;
import com.nocteon.nocteon_api.cart.proposal.VariantChoiceRequiredException;

@ExtendWith(MockitoExtension.class)
class CartProposalServiceTest {

    @Mock private ProductVariantRepository variantRepository;
    @Mock private CartProposalStore proposalStore;
    @Mock private CartService cartService;
    @Mock private TransactionOperations transactions;

    private CartProposalService service;

    @BeforeEach
    void setUp() {
        lenient().when(transactions.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(null);
        });
        service = new CartProposalService(variantRepository, proposalStore, cartService, transactions);
    }

    private static UserPrincipal principal(long id) {
        return UserPrincipal.create(User.builder()
                .id(id).role("CUSTOMER").email("user" + id + "@example.test").username("user" + id).build());
    }

    private static ProductVariant variantWithOptions() {
        Product product = Product.builder()
                .id(1L)
                .slug("brazil-mogiana")
                .isActive(true)
                .translations(Set.of(
                        ProductTranslation.builder().language("en").name("Brazil Mogiana").build(),
                        ProductTranslation.builder().language("ar").name("برازيل موجيانا").build()))
                .build();
        ProductOption option = ProductOption.builder()
                .id(1L)
                .slug("weight")
                .translations(new HashSet<>(Set.of(
                        ProductOptionTranslation.builder().language("en").name("Weight").build(),
                        ProductOptionTranslation.builder().language("ar").name("الوزن").build())))
                .build();
        ProductOptionValue value = ProductOptionValue.builder()
                .id(1L)
                .option(option)
                .slug("250g")
                .translations(new HashSet<>(Set.of(
                        ProductOptionValueTranslation.builder().language("en").value("250g").build(),
                        ProductOptionValueTranslation.builder().language("ar").value("250 جرام").build())))
                .build();
        ProductVariant variant = ProductVariant.builder()
                .id(10L)
                .product(product)
                .sku("SKU-10")
                .price(new BigDecimal("120.00"))
                .stockQuantity(5)
                .reservedQuantity(1)
                .isActive(true)
                .optionValues(new HashSet<>(Set.of(value)))
                .build();
        value.setOption(option);
        return variant;
    }

    private static PendingCartProposal proposal(String sessionId, Long userId, String turnId,
            int quantity, Instant expiresAt, Long variantId) {
        return new PendingCartProposal("p1", sessionId, userId, turnId, variantId, quantity,
                "brazil-mogiana", "Brazil Mogiana", "Weight: 250g",
                new BigDecimal("120.00"), new BigDecimal("240.00"), expiresAt);
    }

    @Test
    void proposeCreatesBoundProposalWithoutMutatingCart() {
        when(variantRepository.findById(10L)).thenReturn(Optional.of(variantWithOptions()));

        CartProposalResponse response = service.propose(10L, 2,
                new AiTurnContext("s1", "turn-1", null, "en"));

        assertThat(response.getProposalId()).isNotBlank();
        assertThat(response.getProductSlug()).isEqualTo("brazil-mogiana");
        assertThat(response.getProductName()).isEqualTo("Brazil Mogiana");
        assertThat(response.getVariantId()).isEqualTo(10L);
        assertThat(response.getVariantLabel()).isEqualTo("Weight: 250g");
        assertThat(response.getQuantity()).isEqualTo(2);
        assertThat(response.getUnitPrice()).isEqualByComparingTo("120.00");
        assertThat(response.getTotalPrice()).isEqualByComparingTo("240.00");
        assertThat(response.getExpiresAt()).isAfter(Instant.now().plusSeconds(500));

        ArgumentCaptor<PendingCartProposal> saved = ArgumentCaptor.forClass(PendingCartProposal.class);
        verify(proposalStore).save(saved.capture());
        assertThat(saved.getValue().sessionId()).isEqualTo("s1");
        assertThat(saved.getValue().userId()).isNull();
        assertThat(saved.getValue().turnId()).isEqualTo("turn-1");
        assertThat(saved.getValue().variantId()).isEqualTo(10L);
        assertThat(saved.getValue().quantity()).isEqualTo(2);
        assertThat(saved.getValue().expiresAt()).isEqualTo(response.getExpiresAt());
        verifyNoInteractions(cartService);
    }

    @Test
    void authenticatedProposalRecordsUserIdAndUsesRequestedLanguage() {
        when(variantRepository.findById(10L)).thenReturn(Optional.of(variantWithOptions()));
        UserPrincipal principal = principal(42L);

        CartProposalResponse response = service.propose(10L, 1,
                new AiTurnContext("s1", "turn-1", principal, "ar"));

        assertThat(response.getProductName()).isEqualTo("برازيل موجيانا");
        assertThat(response.getVariantLabel()).isEqualTo("الوزن: 250 جرام");
        ArgumentCaptor<PendingCartProposal> saved = ArgumentCaptor.forClass(PendingCartProposal.class);
        verify(proposalStore).save(saved.capture());
        assertThat(saved.getValue().userId()).isEqualTo(42L);
    }

    @Test
    void redisProposalSaveHappensOutsideDatabaseTransaction() {
        AtomicBoolean inTransaction = new AtomicBoolean(false);
        org.mockito.Mockito.doAnswer(invocation -> {
            inTransaction.set(true);
            try {
                TransactionCallback<?> callback = invocation.getArgument(0);
                return callback.doInTransaction(null);
            } finally {
                inTransaction.set(false);
            }
        }).when(transactions).execute(any());
        when(variantRepository.findById(10L)).thenReturn(Optional.of(variantWithOptions()));
        org.mockito.Mockito.doAnswer(invocation -> {
            assertThat(inTransaction).isFalse();
            return null;
        }).when(proposalStore).save(any());

        service.propose(10L, 1, new AiTurnContext("s1", "t", null, "en"));

        verify(proposalStore).save(any());
    }

    @Test
    void redisConsumeHappensOutsideDatabaseTransaction() {
        AtomicBoolean inTransaction = new AtomicBoolean(false);
        org.mockito.Mockito.doAnswer(invocation -> {
            inTransaction.set(true);
            try {
                TransactionCallback<?> callback = invocation.getArgument(0);
                return callback.doInTransaction(null);
            } finally {
                inTransaction.set(false);
            }
        }).when(transactions).execute(any());
        when(proposalStore.removeIf(eq("p1"), any())).thenAnswer(invocation -> {
            assertThat(inTransaction).isFalse();
            return Optional.of(proposal("s1", null, "turn-1", 1, Instant.now().plusSeconds(60), 10L));
        });
        when(variantRepository.findById(10L)).thenAnswer(invocation -> {
            assertThat(inTransaction).isTrue();
            return Optional.of(variantWithOptions());
        });

        service.confirm("p1", "s1", null, null);

        verify(proposalStore).removeIf(eq("p1"), any());
        verify(variantRepository).findById(10L);
    }

    @Test
    void proposeRejectsMultipleActiveVariantsWithoutVisitorSelection() {
        ProductVariant chosen = variantWithOptions();
        ProductVariant other = ProductVariant.builder()
                .id(20L)
                .product(chosen.getProduct())
                .sku("SKU-20")
                .price(new BigDecimal("200.00"))
                .stockQuantity(3)
                .isActive(true)
                .build();
        when(variantRepository.findById(10L)).thenReturn(Optional.of(chosen));
        when(variantRepository.findByProductId(1L)).thenReturn(List.of(chosen, other));

        assertThatThrownBy(() -> service.propose(10L, 1,
                new AiTurnContext("s1", "t", null, "en"), null))
                .isInstanceOf(VariantChoiceRequiredException.class)
                .hasMessageContaining("variantId=10")
                .hasMessageContaining("variantId=20")
                .hasMessageContaining("Ask the visitor");
        verify(proposalStore, never()).save(any());
    }

    @Test
    void proposeRejectsMultipleActiveVariantsWhenSelectionDoesNotMatchChosenVariant() {
        ProductVariant chosen = variantWithOptions();
        ProductVariant other = ProductVariant.builder()
                .id(20L)
                .product(chosen.getProduct())
                .sku("SKU-20")
                .price(new BigDecimal("200.00"))
                .stockQuantity(3)
                .isActive(true)
                .build();
        when(variantRepository.findById(10L)).thenReturn(Optional.of(chosen));
        when(variantRepository.findByProductId(1L)).thenReturn(List.of(chosen, other));

        assertThatThrownBy(() -> service.propose(10L, 1,
                new AiTurnContext("s1", "t", null, "en"), "500g"))
                .isInstanceOf(VariantChoiceRequiredException.class)
                .hasMessageContaining("variantId=10");
        verify(proposalStore, never()).save(any());
    }

    @Test
    void proposeAcceptsMultipleVariantsWhenVisitorSelectionMatchesChosenVariant() {
        ProductVariant chosen = variantWithOptions();
        ProductVariant other = ProductVariant.builder()
                .id(20L)
                .product(chosen.getProduct())
                .sku("SKU-20")
                .price(new BigDecimal("200.00"))
                .stockQuantity(3)
                .isActive(true)
                .build();
        when(variantRepository.findById(10L)).thenReturn(Optional.of(chosen));
        when(variantRepository.findByProductId(1L)).thenReturn(List.of(chosen, other));

        CartProposalResponse response = service.propose(10L, 1,
                new AiTurnContext("s1", "t", null, "en"), "250g");
        assertThat(response.getVariantId()).isEqualTo(10L);

        CartProposalResponse arabicDigits = service.propose(10L, 1,
                new AiTurnContext("s1", "t", null, "en"), "٢٥٠");
        assertThat(arabicDigits.getVariantId()).isEqualTo(10L);
        verify(proposalStore, org.mockito.Mockito.times(2)).save(any());
    }

    @Test
    void proposeUsesStandardLabelWhenVariantHasNoOptions() {
        ProductVariant variant = variantWithOptions();
        variant.setOptionValues(Set.of());
        when(variantRepository.findById(10L)).thenReturn(Optional.of(variant));

        assertThat(service.propose(10L, 1, new AiTurnContext("s1", "t", null, "en")).getVariantLabel())
                .isEqualTo("Standard");
    }

    @Test
    void proposeRejectsInactiveVariantInactiveProductAndInsufficientStock() {
        ProductVariant inactive = variantWithOptions();
        inactive.setActive(false);
        when(variantRepository.findById(10L)).thenReturn(Optional.of(inactive));
        assertThatThrownBy(() -> service.propose(10L, 1, new AiTurnContext("s1", "t", null, "en")))
                .isInstanceOf(ProductVariantNotFoundException.class);

        ProductVariant inactiveProduct = variantWithOptions();
        inactiveProduct.getProduct().setActive(false);
        when(variantRepository.findById(10L)).thenReturn(Optional.of(inactiveProduct));
        assertThatThrownBy(() -> service.propose(10L, 1, new AiTurnContext("s1", "t", null, "en")))
                .isInstanceOf(ProductVariantNotFoundException.class);

        when(variantRepository.findById(10L)).thenReturn(Optional.of(variantWithOptions()));
        assertThatThrownBy(() -> service.propose(10L, 5, new AiTurnContext("s1", "t", null, "en")))
                .isInstanceOf(InsufficientStockException.class)
                .satisfies(ex -> assertThat(((InsufficientStockException) ex).getAvailableQuantity())
                        .isEqualTo(4));
        verify(proposalStore, never()).save(any());
    }

    @Test
    void guestConfirmReturnsGuestLocalActionWithoutCallingCartService() {
        when(proposalStore.removeIf(eq("p1"), any())).thenReturn(Optional.of(
                proposal("s1", null, "turn-1", 2, Instant.now().plusSeconds(60), 10L)));
        when(variantRepository.findById(10L)).thenReturn(Optional.of(variantWithOptions()));

        CartConfirmationResponse response = service.confirm("p1", "s1", null, null);

        assertThat(response.getStatus()).isEqualTo("CONFIRMED");
        assertThat(response.getChannel()).isEqualTo(CartConfirmationChannel.GUEST_LOCAL);
        assertThat(response.getAction().getVariantId()).isEqualTo(10L);
        assertThat(response.getAction().getQuantity()).isEqualTo(2);
        assertThat(response.getAction().getProductSlug()).isEqualTo("brazil-mogiana");
        assertThat(response.getAction().getUnitPrice()).isEqualByComparingTo("120.00");
        assertThat(response.getCartItemCount()).isNull();
        assertThat(response.getCartTotal()).isNull();
        verify(proposalStore).removeIf(eq("p1"), any());
        verifyNoInteractions(cartService);
    }

    @Test
    void confirmUsesRemoveIfWithOwnershipExpiryAndTurnPredicate() {
        when(proposalStore.removeIf(eq("p1"), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.confirm("p1", "s1", principal(42L), "turn-2"))
                .isInstanceOf(CartProposalNotFoundException.class);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.function.Predicate<PendingCartProposal>> captor =
                ArgumentCaptor.forClass(java.util.function.Predicate.class);
        verify(proposalStore).removeIf(eq("p1"), captor.capture());
        PendingCartProposal valid = proposal("s1", 42L, "turn-1", 1,
                Instant.now().plusSeconds(60), 10L);
        assertThat(captor.getValue().test(valid)).isTrue();
        assertThat(captor.getValue().test(proposal("other", 42L, "turn-1", 1,
                Instant.now().plusSeconds(60), 10L))).isFalse();
        assertThat(captor.getValue().test(proposal("s1", 43L, "turn-1", 1,
                Instant.now().plusSeconds(60), 10L))).isFalse();
        assertThat(captor.getValue().test(proposal("s1", 42L, "turn-1", 1,
                Instant.now().minusSeconds(1), 10L))).isFalse();
        assertThat(captor.getValue().test(proposal("s1", 42L, "turn-2", 1,
                Instant.now().plusSeconds(60), 10L))).isFalse();
        verifyNoInteractions(cartService);
    }

    @Test
    void cancelPredicateRequiresSessionAndOwner() {
        when(proposalStore.removeIf(eq("p1"), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel("p1", "s1", principal(42L)))
                .isInstanceOf(CartProposalNotFoundException.class);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.function.Predicate<PendingCartProposal>> captor =
                ArgumentCaptor.forClass(java.util.function.Predicate.class);
        verify(proposalStore).removeIf(eq("p1"), captor.capture());
        assertThat(captor.getValue().test(proposal("s1", 42L, "turn-1", 1,
                Instant.now().plusSeconds(60), 10L))).isTrue();
        assertThat(captor.getValue().test(proposal("other", 42L, "turn-1", 1,
                Instant.now().plusSeconds(60), 10L))).isFalse();
        assertThat(captor.getValue().test(proposal("s1", 43L, "turn-1", 1,
                Instant.now().plusSeconds(60), 10L))).isFalse();
    }

    @Test
    void confirmLatestUsesLatestPendingProposalForOwnerSession() {
        when(proposalStore.findLatestProposalId(null, "s1")).thenReturn(Optional.of("p1"));
        when(proposalStore.removeIf(eq("p1"), any())).thenReturn(Optional.of(
                proposal("s1", null, "turn-1", 2, Instant.now().plusSeconds(60), 10L)));
        when(variantRepository.findById(10L)).thenReturn(Optional.of(variantWithOptions()));

        CartConfirmationResponse response = service.confirmLatest("s1", null, "turn-2");

        assertThat(response.getChannel()).isEqualTo(CartConfirmationChannel.GUEST_LOCAL);
        assertThat(response.getProposalId()).isEqualTo("p1");
        verify(proposalStore).findLatestProposalId(null, "s1");
        verify(proposalStore).removeIf(eq("p1"), any());
    }

    @Test
    void confirmLatestRejectsSameTurnLatestProposal() {
        when(proposalStore.findLatestProposalId(null, "s1")).thenReturn(Optional.of("p1"));
        when(proposalStore.removeIf(eq("p1"), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.confirmLatest("s1", null, "turn-1"))
                .isInstanceOf(CartProposalNotFoundException.class);
        verifyNoInteractions(cartService);
    }

    @Test
    void confirmLatestWithoutPendingProposalIsNotFound() {
        when(proposalStore.findLatestProposalId(null, "s1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.confirmLatest("s1", null, "turn-2"))
                .isInstanceOf(CartProposalNotFoundException.class);
        verify(proposalStore, never()).removeIf(any(), any());
    }

    @Test
    void authenticatedConfirmAddsToServerCartAndReturnsSummary() {
        UserPrincipal principal = principal(42L);
        when(proposalStore.removeIf(eq("p1"), any())).thenReturn(Optional.of(
                proposal("s1", 42L, "turn-1", 2, Instant.now().plusSeconds(60), 10L)));
        when(variantRepository.findById(10L)).thenReturn(Optional.of(variantWithOptions()));
        when(cartService.addItem(any(CartItemRequest.class), eq(principal)))
                .thenReturn(CartResponse.builder()
                        .items(List.of()).itemCount(3).total(new BigDecimal("360.00")).build());

        CartConfirmationResponse response = service.confirm("p1", "s1", principal, null);

        assertThat(response.getChannel()).isEqualTo(CartConfirmationChannel.SERVER_CART);
        assertThat(response.getCartItemCount()).isEqualTo(3);
        assertThat(response.getCartTotal()).isEqualByComparingTo("360.00");
        ArgumentCaptor<CartItemRequest> request = ArgumentCaptor.forClass(CartItemRequest.class);
        verify(cartService).addItem(request.capture(), eq(principal));
        assertThat(request.getValue().getVariantId()).isEqualTo(10L);
        assertThat(request.getValue().getQuantity()).isEqualTo(2);
    }

    @Test
    void confirmRejectsWrongSessionAndWrongUserWithoutConsuming() {
        when(proposalStore.removeIf(eq("p1"), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.confirm("p1", "other-session", principal(42L), null))
                .isInstanceOf(CartProposalNotFoundException.class);
        verify(proposalStore).removeIf(eq("p1"), any());
        verifyNoInteractions(cartService);

        when(proposalStore.removeIf(eq("p2"), any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.confirm("p2", "s1", principal(43L), null))
                .isInstanceOf(CartProposalNotFoundException.class);
        verify(proposalStore).removeIf(eq("p2"), any());
        verifyNoInteractions(cartService);
    }

    @Test
    void confirmRejectsSameTurnToolConfirmation() {
        when(proposalStore.removeIf(eq("p1"), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.confirm("p1", "s1", null, "turn-1"))
                .isInstanceOf(CartProposalNotFoundException.class);
        verifyNoInteractions(cartService);
    }

    @Test
    void confirmRejectsExpiredProposal() {
        when(proposalStore.removeIf(eq("p1"), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.confirm("p1", "s1", null, null))
                .isInstanceOf(CartProposalNotFoundException.class);
        verifyNoInteractions(cartService);
    }

    @Test
    void confirmRevalidatesVariantAndStock() {
        when(proposalStore.removeIf(eq("p1"), any())).thenReturn(Optional.of(
                proposal("s1", null, "turn-1", 1, Instant.now().plusSeconds(60), 10L)));
        when(variantRepository.findById(10L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.confirm("p1", "s1", null, null))
                .isInstanceOf(ProductVariantNotFoundException.class);

        when(proposalStore.removeIf(eq("p2"), any())).thenReturn(Optional.of(
                proposal("s1", null, "turn-1", 5, Instant.now().plusSeconds(60), 10L)));
        when(variantRepository.findById(10L)).thenReturn(Optional.of(variantWithOptions()));
        assertThatThrownBy(() -> service.confirm("p2", "s1", null, null))
                .isInstanceOf(InsufficientStockException.class);
        verifyNoInteractions(cartService);
    }

    @Test
    void cancelRemovesOwnedProposalAndClearsLatestIndex() {
        PendingCartProposal owned = proposal("s1", 42L, "turn-1", 1,
                Instant.now().plusSeconds(60), 10L);
        when(proposalStore.removeIf(eq("p1"), any())).thenReturn(Optional.of(owned));

        service.cancel("p1", "s1", principal(42L));

        verify(proposalStore).removeIf(eq("p1"), any());
        verify(proposalStore).clearLatestIfMatches(owned);
    }

    @Test
    void cancelMissingProposalIsNotFound() {
        when(proposalStore.removeIf(eq("missing"), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel("missing", "s1", null))
                .isInstanceOf(CartProposalNotFoundException.class);
    }
}
