package com.nocteon.nocteon_api.cart.dto.request;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import lombok.Getter;
import lombok.Setter;

/** The guest cart to merge into the logged-in user's server cart, optionally. */
@Getter
@Setter
public class MergeCartRequest {

    @NotEmpty(message = "{validation.cart.items.notEmpty}")
    @Valid
    private List<MergeCartItemRequest> items;
}
