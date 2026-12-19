package com.nocteon.nocteon_api.product.dto.response;

import java.math.BigDecimal;
import java.util.List;

import com.nocteon.nocteon_api.product.dto.response.summary.ProductOptionValueSummary;


import lombok.Builder;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Builder
public class ProductVariantResponse {
    private Long id;
    private String sku;
    /** FE-15: the variant's barcode, or {@code null} when it has none. Unique when set. */
    private String barcode;
    private BigDecimal price;
    private BigDecimal compareAtPrice;
    private BigDecimal costPrice;
    /** The variant's own photo, or {@code null} to use the product gallery. */
    private String imageUrl;
    private int stockQuantity;
    private int reservedQuantity;
    /** Sellable units right now: stockQuantity - reservedQuantity (never negative). */
    private int availableStock;
    private int reorderThreshold;
    /** availableStock > 0 && availableStock <= reorderThreshold. */
    private boolean lowStock;
    private Integer discountPercentage;
    private boolean isActive;
    private List<ProductOptionValueSummary> optionValues;
}