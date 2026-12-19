package com.nocteon.nocteon_api.cart.service;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;

import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.cart.dto.request.CartItemRequest;
import com.nocteon.nocteon_api.cart.dto.response.CartItemResponse;
import com.nocteon.nocteon_api.cart.dto.response.CartResponse;
import com.nocteon.nocteon_api.cart.entity.Cart;
import com.nocteon.nocteon_api.cart.entity.CartItem;
import com.nocteon.nocteon_api.cart.repository.CartItemRepository;
import com.nocteon.nocteon_api.cart.repository.CartRepository;
import com.nocteon.nocteon_api.common.exception.notFound.CartItemNotFoundException;
import com.nocteon.nocteon_api.common.exception.notFound.ProductVariantNotFoundException;
import com.nocteon.nocteon_api.common.exception.product.InsufficientStockException;
import com.nocteon.nocteon_api.common.util.DiscountCalculator;
import com.nocteon.nocteon_api.product.entity.Product;
import com.nocteon.nocteon_api.product.entity.ProductMedia;
import com.nocteon.nocteon_api.product.entity.ProductTranslation;
import com.nocteon.nocteon_api.product.entity.ProductVariant;
import com.nocteon.nocteon_api.product.mapper.ProductOptionValueMapper;
import com.nocteon.nocteon_api.product.repository.ProductMediaRepository;
import com.nocteon.nocteon_api.product.repository.ProductTranslationRepository;
import com.nocteon.nocteon_api.product.repository.ProductVariantRepository;

import org.springframework.transaction.annotation.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class CartService {
    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final ProductVariantRepository variantRepository;
    private final ProductTranslationRepository productTranslationRepository;
    private final ProductMediaRepository productMediaRepository;

    private static final int LOW_STOCK_THRESHOLD = 5;

    /**
     * The caller's cart, created on first access.
     *
     * <p>NOT {@code readOnly}: a user with no cart row gets one written, and a
     * read-only transaction makes that first INSERT fail (QA-102).
     */
    @Transactional
    public CartResponse getCart(UserPrincipal principal) {
        Cart cart = getOrCreateCart(principal.getUserId());
        return buildResponse(cart);
    }

    @Transactional
    public CartResponse addItem(CartItemRequest request, UserPrincipal principal) {
        Cart cart = getOrCreateCartForUpdate(principal.getUserId());

        ProductVariant variant = variantRepository.findById(request.getVariantId())
                .orElseThrow(() -> new ProductVariantNotFoundException());

        if (!variant.isActive()) {
            throw new ProductVariantNotFoundException();
        }
        if (variant.getAvailableStock() < request.getQuantity()) {
            throw new InsufficientStockException(variant.getAvailableStock());
        }

        // Stock is reserved at checkout (order creation), not at cart time, to avoid
        // double-counting. Availability is re-checked atomically at order creation.

        cartItemRepository
                .findByCartIdAndProductVariantId(cart.getId(), variant.getId())
                .ifPresentOrElse(
                        existing -> {
                            int newQty = existing.getQuantity() + request.getQuantity();
                            if (newQty > variant.getAvailableStock()) {
                                throw new InsufficientStockException(variant.getAvailableStock());
                            }
                            existing.setQuantity(newQty);
                            cartItemRepository.save(existing);
                        },
                        () -> {
                            CartItem item = cartItemRepository.save(CartItem.builder()
                                    .cart(cart)
                                    .productVariant(variant)
                                    .quantity(request.getQuantity())
                                    .build());
                            // buildResponse reads cart.getItems(); adding through
                            // the owning collection is what makes a fresh cart's
                            // response include the item it just accepted (QA-102).
                            cart.getItems().add(item);
                        });

        if ("CONVERTED".equals(cart.getStatus())) {
            cart.setStatus("ACTIVE");
            cart.setConvertedOrderId(null);
        }

        // Update last_activity_at so the dashboard's "last activity" and
        // abandoned-cart detection reflect real basket activity.
        cart.setLastActivityAt(java.time.Instant.now());
        cartRepository.save(cart);

        return buildResponse(cart);
    }

    @Transactional
    public CartResponse updateItem(Long itemId, int quantity, UserPrincipal principal) {
        Cart cart = getOrCreateCartForUpdate(principal.getUserId());

        CartItem item = cartItemRepository.findById(itemId)
                .orElseThrow(CartItemNotFoundException::new);

        if (!item.getCart().getId().equals(cart.getId())) {
            throw new CartItemNotFoundException();
        }

        ProductVariant variant = item.getProductVariant();

        if (quantity <= 0) {
            cart.getItems().remove(item);
        } else {
            if (quantity > variant.getAvailableStock()) {
                throw new InsufficientStockException(variant.getAvailableStock());
            }
            item.setQuantity(quantity);
            cartItemRepository.save(item);
        }

        cart.setLastActivityAt(java.time.Instant.now());
        cartRepository.save(cart);

        return buildResponse(cart);
    }

    @Transactional
    public CartResponse removeItem(Long itemId, UserPrincipal principal) {
        Cart cart = getOrCreateCartForUpdate(principal.getUserId());

        CartItem item = cartItemRepository.findById(itemId)
                .orElseThrow(CartItemNotFoundException::new);

        if (!item.getCart().getId().equals(cart.getId())) {
            throw new CartItemNotFoundException();
        }

        cart.getItems().remove(item);

        cart.setLastActivityAt(java.time.Instant.now());
        cartRepository.save(cart);

        return buildResponse(cart);
    }

    @Transactional
    public void clearCart(Long userId) {
        Cart cart = getOrCreateCartForUpdate(userId);
        cart.getItems().clear();
        cart.setLastActivityAt(java.time.Instant.now());
        cartRepository.save(cart);
    }

    private Cart getOrCreateCart(Long userId) {
        cartRepository.insertIfAbsent(userId);
        return cartRepository.findByUserId(userId)
                .orElseThrow(() -> new IllegalStateException("Cart row missing after upsert for user " + userId));
    }

    /**
     * Serializes cart mutations for one user: after the concurrency-safe insert,
     * lock the cart row so two concurrent adds cannot each see "no line" and
     * create duplicate rows or lose an increment.
     */
    private Cart getOrCreateCartForUpdate(Long userId) {
        cartRepository.insertIfAbsent(userId);
        return cartRepository.findByUserIdForUpdate(userId)
                .orElseThrow(() -> new IllegalStateException("Cart row missing after upsert for user " + userId));
    }

    private CartResponse buildResponse(Cart cart) {
        String language = LocaleContextHolder.getLocale().getLanguage();

        List<CartItemResponse> items = cart.getItems().stream()
                .map(item -> {
                    ProductVariant variant = item.getProductVariant();
                    Product product = variant.getProduct();

                    String productName = productTranslationRepository
                            .findByProductIdAndLanguage(product.getId(), language)
                            .map(ProductTranslation::getName)
                            .orElse(product.getSlug());

                    String imageUrl = productMediaRepository
                            .findByProductIdAndIsPrimary(product.getId(), true)
                            .map(ProductMedia::getUrl)
                            .orElse(null);

                    BigDecimal price = variant.getPrice();
                    BigDecimal compareAtPrice = variant.getCompareAtPrice();

                    BigDecimal subtotal = price.multiply(BigDecimal.valueOf(item.getQuantity()));

                    return CartItemResponse.builder()
                            .id(item.getId())
                            .variantId(variant.getId())
                            .sku(variant.getSku())
                            .productSlug(product.getSlug())
                            .optionValues(ProductOptionValueMapper.buildSummaries(variant, language))
                            .productName(productName)
                            .primaryImageUrl(imageUrl)
                            .price(price)
                            .compareAtPrice(compareAtPrice)
                            .discountPercentage(DiscountCalculator.calculate(price, compareAtPrice))
                            .quantity(item.getQuantity())
                            .subtotal(subtotal)
                            .build();
                })
                .toList();

        BigDecimal total = items.stream()
                .map(CartItemResponse::getSubtotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return CartResponse.builder()
                .id(cart.getId())
                .items(items)
                .total(total)
                .itemCount(items.size())
                .build();
    }
}
