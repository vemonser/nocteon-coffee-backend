package com.nocteon.nocteon_api.cart.proposal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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

    @Transactional(readOnly = true)
    public CartProposalResponse propose(Long variantId, Integer quantity, AiTurnContext context) {
        if (context == null || !StringUtils.hasText(context.sessionId())) {
            throw new IllegalArgumentException("A chat session is required to propose a cart item");
        }
        if (variantId == null) {
            throw new ProductVariantNotFoundException();
        }
        if (quantity == null || quantity < 1) {
            throw new IllegalArgumentException("Quantity must be at least one");
        }

        ProductVariant variant = variantRepository.findById(variantId)
                .filter(ProductVariant::isActive)
                .filter(this::productIsActive)
                .orElseThrow(ProductVariantNotFoundException::new);

        int available = variant.getAvailableStock();
        if (quantity > available) {
            throw new InsufficientStockException(available);
        }

        String language = context.language();
        String productSlug = variant.getProduct().getSlug();
        String productName = productName(variant.getProduct(), language);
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
        proposalStore.save(proposal);

        return CartProposalResponse.builder()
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
    }

    @Transactional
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

        ProductVariant variant = variantRepository.findById(proposal.variantId())
                .filter(ProductVariant::isActive)
                .filter(this::productIsActive)
                .orElseThrow(ProductVariantNotFoundException::new);
        int available = variant.getAvailableStock();
        if (proposal.quantity() > available) {
            throw new InsufficientStockException(available);
        }

        CartActionResponse action = CartActionResponse.builder()
                .variantId(variant.getId())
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
        item.setVariantId(variant.getId());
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
}
