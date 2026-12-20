package com.nocteon.nocteon_api.cart.proposal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.util.StringUtils;

import com.nocteon.nocteon_api.ai.service.AiTurnContext;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.cart.dto.request.CartItemRequest;
import com.nocteon.nocteon_api.cart.dto.response.CartResponse;
import com.nocteon.nocteon_api.cart.service.CartService;
import com.nocteon.nocteon_api.common.exception.notFound.ProductVariantNotFoundException;
import com.nocteon.nocteon_api.common.exception.product.InsufficientStockException;
import com.nocteon.nocteon_api.product.dto.response.summary.ProductOptionValueSummary;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductTranslation;
import com.nocteon.nocteon_api.product.entity.ProductVariant;
import com.nocteon.nocteon_api.product.mapper.ProductOptionValueMapper;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class CartProposalService {

    private final ProductVariantRepository variantRepository;
    private final CartProposalStore proposalStore;
    private final CartService cartService;
    private final TransactionOperations transactions;

    public CartProposalResponse propose(Long variantId, Integer quantity, AiTurnContext context) {
        return propose(variantId, quantity, context, null);
    }

    public CartProposalResponse propose(Long variantId, Integer quantity, AiTurnContext context,
            String visitorSelection) {
        if (context == null || !StringUtils.hasText(context.sessionId())) {
            throw new IllegalArgumentException("A chat session is required to propose a cart item");
        }
        if (variantId == null) {
            throw new ProductVariantNotFoundException();
        }
        if (quantity == null || quantity < 1) {
            throw new IllegalArgumentException("Quantity must be at least one");
        }

        // Database reads are confined to this transaction; the Redis proposal save happens after
        // the transaction closes so a slow Redis call never pins a pooled DB connection.
        ProposalDraft draft = transactions.execute(status ->
                buildDraft(variantId, quantity, context, visitorSelection));
        proposalStore.save(draft.proposal());
        return draft.response();
    }

    private ProposalDraft buildDraft(Long variantId, Integer quantity, AiTurnContext context,
            String visitorSelection) {
        ProductVariant variant = variantRepository.findById(variantId)
                .filter(ProductVariant::isActive)
                .filter(this::productIsActive)
                .orElseThrow(ProductVariantNotFoundException::new);

        String language = context.language();
        Product product = variant.getProduct();
        List<ProductVariant> activeVariants = variantRepository.findByProductId(product.getId()).stream()
                .filter(ProductVariant::isActive)
                .toList();
        boolean ambiguous = activeVariants.stream()
                .anyMatch(candidate -> !Objects.equals(candidate.getId(), variant.getId()));
        if (ambiguous && !selectionMatches(variant, visitorSelection, language)) {
            String choices = activeVariants.stream()
                    .map(candidate -> "variantId=" + candidate.getId()
                            + " (" + variantLabel(candidate, language) + ")")
                    .collect(Collectors.joining(", "));
            throw new VariantChoiceRequiredException(
                    "This product has multiple variants. Ask the visitor which one they want before "
                            + "proposing: " + choices + ". Then pass the visitor's exact choice as "
                            + "visitorSelection. Do not choose silently.");
        }

        int available = variant.getAvailableStock();
        if (quantity > available) {
            throw new InsufficientStockException(available);
        }

        String productSlug = product.getSlug();
        String productName = productName(product, language);
        String variantLabel = variantLabel(variant, language);
        BigDecimal unitPrice = variant.getPrice() == null ? BigDecimal.ZERO : variant.getPrice();
        BigDecimal totalPrice = unitPrice.multiply(BigDecimal.valueOf(quantity));
        Instant expiresAt = Instant.now().plus(CartProposalStore.TTL);
        String proposalId = UUID.randomUUID().toString();

        PendingCartProposal proposal = new PendingCartProposal(
                proposalId,
                context.sessionId().trim(),
                context.userId(),
                context.turnId(),
                variant.getId(),
                quantity,
                productSlug,
                productName,
                variantLabel,
                unitPrice,
                totalPrice,
                expiresAt);
        CartProposalResponse response = CartProposalResponse.builder()
                .proposalId(proposalId)
                .productSlug(productSlug)
                .productName(productName)
                .variantId(variant.getId())
                .variantLabel(variantLabel)
                .quantity(quantity)
                .unitPrice(unitPrice)
                .totalPrice(totalPrice)
                .expiresAt(expiresAt)
                .build();
        return new ProposalDraft(proposal, response);
    }

    public CartConfirmationResponse confirm(String proposalId, String sessionId,
            UserPrincipal principal, String currentTurnId) {
        if (!StringUtils.hasText(proposalId) || !StringUtils.hasText(sessionId)) {
            throw new CartProposalNotFoundException();
        }
        PendingCartProposal proposal = proposalStore.consume(proposalId)
                .orElseThrow(CartProposalNotFoundException::new);

        Long principalId = principal == null ? null : principal.getUserId();
        boolean wrongOwner = !sessionId.trim().equals(proposal.sessionId())
                || !Objects.equals(proposal.userId(), principalId);
        boolean expired = proposal.expiresAt() == null || !proposal.expiresAt().isAfter(Instant.now());
        boolean sameTurn = currentTurnId != null && currentTurnId.equals(proposal.turnId());
        if (wrongOwner || expired || sameTurn) {
            throw new CartProposalNotFoundException();
        }

        // Revalidation runs in its own short read transaction, outside the Redis consume above.
        transactions.execute(status -> {
            revalidate(proposal);
            return null;
        });

        CartActionResponse action = CartActionResponse.builder()
                .variantId(proposal.variantId())
                .quantity(proposal.quantity())
                .productSlug(proposal.productSlug())
                .productName(proposal.productName())
                .variantLabel(proposal.variantLabel())
                .unitPrice(proposal.unitPrice())
                .build();

        if (principal == null) {
            return CartConfirmationResponse.builder()
                    .proposalId(proposal.proposalId())
                    .status("CONFIRMED")
                    .channel(CartConfirmationChannel.GUEST_LOCAL)
                    .action(action)
                    .build();
        }

        CartItemRequest item = new CartItemRequest();
        item.setVariantId(proposal.variantId());
        item.setQuantity(proposal.quantity());
        CartResponse cart = cartService.addItem(item, principal);

        return CartConfirmationResponse.builder()
                .proposalId(proposal.proposalId())
                .status("CONFIRMED")
                .channel(CartConfirmationChannel.SERVER_CART)
                .action(action)
                .cartItemCount(cart == null ? null : cart.getItemCount())
                .cartTotal(cart == null ? null : cart.getTotal())
                .build();
    }

    private void revalidate(PendingCartProposal proposal) {
        ProductVariant variant = variantRepository.findById(proposal.variantId())
                .filter(ProductVariant::isActive)
                .filter(this::productIsActive)
                .orElseThrow(ProductVariantNotFoundException::new);
        int available = variant.getAvailableStock();
        if (proposal.quantity() > available) {
            throw new InsufficientStockException(available);
        }
    }

    /**
     * Confirms the latest pending proposal for this session + owner. Used by the textual
     * confirmation tool because a new chat turn does not replay prior tool-call arguments.
     */
    public CartConfirmationResponse confirmLatest(String sessionId, UserPrincipal principal,
            String currentTurnId) {
        if (!StringUtils.hasText(sessionId)) {
            throw new CartProposalNotFoundException();
        }
        Long ownerId = principal == null ? null : principal.getUserId();
        String proposalId = proposalStore.findLatestProposalId(ownerId, sessionId)
                .orElseThrow(CartProposalNotFoundException::new);
        return confirm(proposalId, sessionId, principal, currentTurnId);
    }

    public void cancel(String proposalId, String sessionId, UserPrincipal principal) {
        if (!StringUtils.hasText(proposalId) || !StringUtils.hasText(sessionId)) {
            throw new CartProposalNotFoundException();
        }
        PendingCartProposal proposal = proposalStore.find(proposalId)
                .orElseThrow(CartProposalNotFoundException::new);
        Long principalId = principal == null ? null : principal.getUserId();
        if (!sessionId.trim().equals(proposal.sessionId())
                || !Objects.equals(proposal.userId(), principalId)) {
            throw new CartProposalNotFoundException();
        }
        proposalStore.delete(proposalId);
        proposalStore.clearLatestIfMatches(proposal);
    }

    private boolean productIsActive(ProductVariant variant) {
        return variant.getProduct() != null && variant.getProduct().isActive();
    }

    private static String productName(Product product, String language) {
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

    private static boolean selectionMatches(ProductVariant variant, String visitorSelection,
            String language) {
        if (!StringUtils.hasText(visitorSelection)) {
            return false;
        }
        String selection = normalizeChoice(visitorSelection);
        String selectionDigits = selection.replaceAll("[^0-9]", "");
        List<ProductOptionValueSummary> summaries;
        try {
            summaries = variant.getOptionValues() == null || variant.getOptionValues().isEmpty()
                    ? List.of()
                    : ProductOptionValueMapper.buildSummaries(variant, language);
        } catch (Exception e) {
            summaries = List.of();
        }
        if (summaries.isEmpty()) {
            return selection.equals(String.valueOf(variant.getId()))
                    || selection.replaceAll("[^0-9]", "").equals(String.valueOf(variant.getId()));
        }
        for (ProductOptionValueSummary summary : summaries) {
            String value = normalizeChoice(summary.getValue());
            String slug = normalizeChoice(summary.getValueSlug());
            if (value.length() >= 2 && (selection.contains(value) || value.contains(selection))) {
                return true;
            }
            if (slug.length() >= 2 && (selection.contains(slug) || slug.contains(selection))) {
                return true;
            }
            String valueDigits = value.replaceAll("[^0-9]", "");
            if (!valueDigits.isEmpty() && valueDigits.equals(selectionDigits)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeChoice(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase();
        StringBuilder digits = new StringBuilder();
        for (char c : normalized.toCharArray()) {
            if (c >= '٠' && c <= '٩') {
                digits.append((char) ('0' + (c - '٠')));
            } else if (c >= '۰' && c <= '۹') {
                digits.append((char) ('0' + (c - '۰')));
            } else {
                digits.append(c);
            }
        }
        return digits.toString().replaceAll("\\s+", " ");
    }

    private static String variantLabel(ProductVariant variant, String language) {
        if (variant.getOptionValues() == null || variant.getOptionValues().isEmpty()) {
            return "Standard";
        }
        try {
            List<ProductOptionValueSummary> summaries =
                    ProductOptionValueMapper.buildSummaries(variant, language);
            if (summaries.isEmpty()) {
                return "Standard";
            }
            return summaries.stream()
                    .map(summary -> summary.getOptionName() + ": " + summary.getValue())
                    .collect(Collectors.joining(", "));
        } catch (Exception e) {
            log.warn("Variant option labels unavailable, using Standard: {}", e.getMessage());
            return "Standard";
        }
    }

    private record ProposalDraft(PendingCartProposal proposal, CartProposalResponse response) {
    }
}
