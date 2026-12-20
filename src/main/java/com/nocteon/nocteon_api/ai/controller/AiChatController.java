package com.nocteon.nocteon_api.ai.controller;

import java.io.IOException;
import java.util.List;

import org.springframework.ai.chat.messages.Message;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.nocteon.nocteon_api.ai.config.AiProperties;
import com.nocteon.nocteon_api.ai.dto.event.AiChatStreamEvent;
import com.nocteon.nocteon_api.ai.dto.request.CartProposalDecisionRequest;
import com.nocteon.nocteon_api.ai.dto.request.ChatRequest;
import com.nocteon.nocteon_api.ai.dto.response.ChatMessageResponse;
import com.nocteon.nocteon_api.ai.exception.AiUnavailableException;
import com.nocteon.nocteon_api.ai.service.AiChatService;
import com.nocteon.nocteon_api.ai.service.AiChatSessionStore;
import com.nocteon.nocteon_api.ai.service.AiChatStream;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.cart.proposal.CartConfirmationResponse;
import com.nocteon.nocteon_api.cart.proposal.CartProposalService;
import com.nocteon.nocteon_api.common.dto.ApiResponse;
import com.nocteon.nocteon_api.common.exception.RateLimitExceededException;
import com.nocteon.nocteon_api.common.ratelimit.RateLimiterService;
import com.nocteon.nocteon_api.common.util.ClientIpResolver;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import reactor.core.Disposable;

/**
 * The coffee assistant, over HTTP.
 *
 * <p>Public on purpose: there is no authenticated principal required for chat, and guest cart
 * actions stay in the browser while authenticated identities are derived only from the JWT. The
 * system prompt, tools and policy/order/cart services enforce every data boundary.
 *
 * <p>{@code AI_CHATBOT_ENABLED} and {@code AI_ENABLED} gate every endpoint of this feature,
 * including history, clear and cart confirmation, so a switched-off assistant cannot leak a stale
 * transcript or mutate a cart.
 */
@RestController
@RequestMapping("/api/ai/chat")
@RequiredArgsConstructor
@Slf4j
public class AiChatController {

    private static final long STREAM_TIMEOUT_MS = 120_000L;

    private final AiChatService aiChatService;
    private final AiChatSessionStore sessionStore;
    private final CartProposalService cartProposalService;
    private final AiProperties properties;
    private final RateLimiterService rateLimiterService;
    private final ClientIpResolver clientIpResolver;

    /**
     * One streamed turn.
     *
     * <p>Returns an SSE stream carrying {@code text.delta}, {@code products},
     * {@code cart.proposal}, {@code cart.confirmed}, {@code error} and {@code done} events. The
     * upstream subscription is disposed when the client disconnects, times out or errors.
     */
    @PostMapping("/stream")
    public SseEmitter stream(
            @Valid @RequestBody ChatRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            HttpServletRequest httpRequest) {
        requireChatbotEnabled();

        String identifier = principal != null
                ? "user:" + principal.getUserId()
                : "ip:" + clientIpResolver.resolve(httpRequest);
        if (!rateLimiterService.tryConsumeChat(identifier)) {
            throw new RateLimitExceededException();
        }

        AiChatStream stream = aiChatService.stream(
                request.getMessage(), request.getSessionId(), request.getLocale(), principal);
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        Disposable subscription = stream.events().subscribe(
                event -> {
                    try {
                        send(emitter, event);
                    } catch (Exception e) {
                        emitter.completeWithError(e);
                    }
                },
                error -> {
                    log.warn("Chat stream terminated unexpectedly: {}", error.getMessage());
                    emitter.complete();
                },
                emitter::complete);
        emitter.onCompletion(subscription::dispose);
        emitter.onTimeout(() -> {
            subscription.dispose();
            emitter.complete();
        });
        emitter.onError(error -> subscription.dispose());
        return emitter;
    }

    private static void send(SseEmitter emitter, AiChatStreamEvent event) throws IOException {
        String name;
        Object payload;
        if (event instanceof AiChatStreamEvent.TextDelta textDelta) {
            name = "text.delta";
            payload = textDelta;
        } else if (event instanceof AiChatStreamEvent.Products products) {
            name = "products";
            payload = products;
        } else if (event instanceof AiChatStreamEvent.CartProposal proposal) {
            name = "cart.proposal";
            payload = proposal.proposal();
        } else if (event instanceof AiChatStreamEvent.CartConfirmed confirmed) {
            name = "cart.confirmed";
            payload = confirmed.confirmation();
        } else if (event instanceof AiChatStreamEvent.StreamError error) {
            name = "error";
            payload = error;
        } else if (event instanceof AiChatStreamEvent.Done done) {
            name = "done";
            payload = done;
        } else {
            throw new IllegalStateException("Unknown chat stream event");
        }
        emitter.send(SseEmitter.event().name(name).data(payload, MediaType.APPLICATION_JSON));
    }

    /**
     * The stored conversation, oldest first.
     */
    @GetMapping("/history")
    public ResponseEntity<ApiResponse<List<ChatMessageResponse>>> history(
            @RequestParam String sessionId) {
        requireChatbotEnabled();

        List<ChatMessageResponse> messages = sessionStore.history(sessionId).stream()
                .map(AiChatController::toResponse)
                .toList();

        return ResponseEntity.ok(ApiResponse.success(messages, "History retrieved"));
    }

    /**
     * Explicit UI confirmation for a pending cart proposal.
     */
    @PostMapping("/cart/confirm")
    public ResponseEntity<ApiResponse<CartConfirmationResponse>> confirmCart(
            @Valid @RequestBody CartProposalDecisionRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        requireChatbotEnabled();

        return ResponseEntity.ok(ApiResponse.success(
                cartProposalService.confirm(
                        request.getProposalId(), request.getSessionId(), principal, null),
                "Cart item confirmed"));
    }

    /**
     * Cancels a pending cart proposal so a later confirm cannot apply it.
     */
    @PostMapping("/cart/cancel")
    public ResponseEntity<ApiResponse<Void>> cancelCart(
            @Valid @RequestBody CartProposalDecisionRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        requireChatbotEnabled();

        cartProposalService.cancel(request.getProposalId(), request.getSessionId(), principal);
        return ResponseEntity.ok(ApiResponse.success(null, "Cart proposal cancelled"));
    }

    /**
     * Forgets a conversation.
     */
    @DeleteMapping("/session")
    public ResponseEntity<ApiResponse<Void>> clear(@RequestParam String sessionId) {
        requireChatbotEnabled();

        sessionStore.clear(sessionId);

        return ResponseEntity.ok(ApiResponse.success(null, "Session cleared"));
    }

    private void requireChatbotEnabled() {
        if (!properties.isEnabled() || !properties.isChatbotEnabled()) {
            throw new AiUnavailableException();
        }
    }

    private static ChatMessageResponse toResponse(Message message) {
        return ChatMessageResponse.builder()
                .role(message.getMessageType().getValue())
                .content(message.getText())
                .build();
    }
}
