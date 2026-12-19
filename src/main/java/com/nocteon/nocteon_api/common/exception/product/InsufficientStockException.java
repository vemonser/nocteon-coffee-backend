package com.nocteon.nocteon_api.common.exception.product;

import java.util.Map;

import org.springframework.http.HttpStatus;

import com.nocteon.nocteon_api.common.exception.BaseApiException;

public class InsufficientStockException extends BaseApiException {

    private final int availableQuantity;

    public InsufficientStockException(int availableQuantity) {
        super("error.product.insufficientStock", HttpStatus.CONFLICT, null, "INSUFFICIENT_STOCK");
        this.availableQuantity = availableQuantity;
    }

    public int getAvailableQuantity() {
        return availableQuantity;
    }

    @Override
    public Object[] getMessageArgs() {
        return new Object[]{availableQuantity};
    }

    @Override
    public Map<String, Object> getDetails() {
        return Map.of("availableQuantity", availableQuantity);
    }
}