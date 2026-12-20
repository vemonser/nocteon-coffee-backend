package com.nocteon.nocteon_api.ai.dto.event;

import java.util.List;

import com.nocteon.nocteon_api.cart.proposal.CartConfirmationResponse;
import com.nocteon.nocteon_api.cart.proposal.CartProposalResponse;
import com.nocteon.nocteon_api.product.dto.response.ProductCardResponse;

public sealed interface AiChatStreamEvent {

    record TextDelta(String delta) implements AiChatStreamEvent {
    }

    record Products(List<ProductCardResponse> products) implements AiChatStreamEvent {
    }

    record CartProposal(CartProposalResponse proposal) implements AiChatStreamEvent {
    }

    record CartConfirmed(CartConfirmationResponse confirmation) implements AiChatStreamEvent {
    }

    record StreamError(String code, String message) implements AiChatStreamEvent {
    }

    record Done(String sessionId, String finishReason) implements AiChatStreamEvent {
    }
}
