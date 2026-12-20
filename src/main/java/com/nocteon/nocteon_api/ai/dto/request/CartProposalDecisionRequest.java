package com.nocteon.nocteon_api.ai.dto.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CartProposalDecisionRequest {

    @NotBlank(message = "{validation.chat.cart.sessionId.notBlank}")
    private String sessionId;

    @NotBlank(message = "{validation.chat.cart.proposalId.notBlank}")
    private String proposalId;
}
