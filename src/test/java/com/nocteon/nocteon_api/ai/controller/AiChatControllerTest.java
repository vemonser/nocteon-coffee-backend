package com.nocteon.nocteon_api.ai.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.context.MessageSource;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.cart.proposal.CartActionResponse;
import com.nocteon.nocteon_api.cart.proposal.CartConfirmationChannel;
import com.nocteon.nocteon_api.cart.proposal.CartConfirmationResponse;
import com.nocteon.nocteon_api.cart.proposal.CartProposalService;
import com.nocteon.nocteon_api.common.dto.ApiResponse;
import com.nocteon.nocteon_api.common.exception.RateLimitExceededException;
import com.nocteon.nocteon_api.common.ratelimit.RateLimiterService;
import com.nocteon.nocteon_api.common.util.ClientIpResolver;

import jakarta.servlet.http.HttpServletRequest;
import reactor.core.publisher.Flux;

@ExtendWith(MockitoExtension.class)
class AiChatControllerTest {

    @Mock private AiChatService aiChatService;
    @Mock private AiChatSessionStore sessionStore;
    @Mock private CartProposalService cartProposalService;
    @Mock private AiProperties properties;
    @Mock private RateLimiterService rateLimiterService;
    @Mock private ClientIpResolver clientIpResolver;
    @Mock private MessageSource messageSource;
    @Mock private HttpServletRequest httpRequest;

    @InjectMocks private AiChatController controller;

    private void chatbotOff() {
        lenient().when(properties.isEnabled()).thenReturn(true);
        lenient().when(properties.isChatbotEnabled()).thenReturn(false);
    }

    private void chatbotOn() {
        lenient().when(properties.isEnabled()).thenReturn(true);
        lenient().when(properties.isChatbotEnabled()).thenReturn(true);
    }

    private static ChatRequest chatRequest() {
        ChatRequest request = new ChatRequest();
        request.setMessage("hello");
        request.setSessionId("s1");
        request.setLocale("en");
        return request;
    }

    private static CartProposalDecisionRequest decisionRequest() {
        CartProposalDecisionRequest request = new CartProposalDecisionRequest();
        request.setSessionId("s1");
        request.setProposalId("p1");
        return request;
    }

    // --- POST /api/ai/chat/stream ------------------------------------------------------------

    @Test
    void streamIsUnavailableWhileTheChatbotIsOff() {
        chatbotOff();

        assertThatThrownBy(() -> controller.stream(chatRequest(), null, httpRequest))
                .isInstanceOf(AiUnavailableException.class);
        verifyNoInteractions(aiChatService, rateLimiterService, clientIpResolver);
    }

    @Test
    void streamIsUnavailableWhileAiIsOffEntirely() {
        lenient().when(properties.isEnabled()).thenReturn(false);
        lenient().when(properties.isChatbotEnabled()).thenReturn(true);

        assertThatThrownBy(() -> controller.stream(chatRequest(), null, httpRequest))
                .isInstanceOf(AiUnavailableException.class);
        verifyNoInteractions(aiChatService, rateLimiterService);
    }

    @Test
    void streamRateLimitDeniedForIpNeverCallsService() {
        chatbotOn();
        when(clientIpResolver.resolve(httpRequest)).thenReturn("1.2.3.4");
        when(rateLimiterService.tryConsumeChat("ip:1.2.3.4")).thenReturn(false);

        assertThatThrownBy(() -> controller.stream(chatRequest(), null, httpRequest))
                .isInstanceOf(RateLimitExceededException.class);
        verifyNoInteractions(aiChatService);
    }

    @Test
    void streamRateLimitUsesUserIdentifierWhenAuthenticated() {
        chatbotOn();
        UserPrincipal principal = UserPrincipal.create(User.builder()
                .id(42L).role("CUSTOMER").email("u@example.test").username("u").build());
        when(rateLimiterService.tryConsumeChat("user:42")).thenReturn(false);

        assertThatThrownBy(() -> controller.stream(chatRequest(), principal, httpRequest))
                .isInstanceOf(RateLimitExceededException.class);
        verifyNoInteractions(aiChatService, clientIpResolver);
    }

    @Test
    void streamRateLimitOutageFailsOpenAndStillCallsService() {
        chatbotOn();
        when(clientIpResolver.resolve(httpRequest)).thenReturn("1.2.3.4");
        when(rateLimiterService.tryConsumeChat("ip:1.2.3.4"))
                .thenThrow(new RedisConnectionFailureException("redis down"));
        when(aiChatService.stream("hello", "s1", "en", null))
                .thenReturn(new AiChatStream("s1", Flux.<AiChatStreamEvent>empty()));

        SseEmitter emitter = controller.stream(chatRequest(), null, httpRequest);

        assertThat(emitter).isNotNull();
        verify(aiChatService).stream("hello", "s1", "en", null);
    }

    @Test
    void streamDelegatesAndReturnsSseEmitterWhenAllowed() {
        chatbotOn();
        when(clientIpResolver.resolve(httpRequest)).thenReturn("1.2.3.4");
        when(rateLimiterService.tryConsumeChat("ip:1.2.3.4")).thenReturn(true);
        when(aiChatService.stream("hello", "s1", "en", null))
                .thenReturn(new AiChatStream("s1", Flux.<AiChatStreamEvent>empty()));

        SseEmitter emitter = controller.stream(chatRequest(), null, httpRequest);

        assertThat(emitter).isNotNull();
        verify(rateLimiterService).tryConsumeChat("ip:1.2.3.4");
        verify(aiChatService).stream("hello", "s1", "en", null);
    }

    // --- GET /api/ai/chat/history -----------------------------------------------------------

    @Test
    void historyIsUnavailableWhileTheChatbotIsOff() {
        chatbotOff();

        assertThatThrownBy(() -> controller.history("s1", null))
                .isInstanceOf(AiUnavailableException.class);
    }

    @Test
    void historyDoesNotReadTheStoreWhileTheChatbotIsOff() {
        chatbotOff();
        lenient().when(sessionStore.history(null, "s1")).thenReturn(List.of(new UserMessage("hi")));

        assertThatThrownBy(() -> controller.history("s1", null))
                .isInstanceOf(AiUnavailableException.class);

        verify(sessionStore, never()).history(any(), anyString());
    }

    @Test
    void historyIsUnavailableWhileAiIsOffEntirely() {
        lenient().when(properties.isEnabled()).thenReturn(false);
        lenient().when(properties.isChatbotEnabled()).thenReturn(true);

        assertThatThrownBy(() -> controller.history("s1", null))
                .isInstanceOf(AiUnavailableException.class);
    }

    @Test
    void historyReturnsTheStoredConversationWhenTheChatbotIsOn() {
        chatbotOn();
        Message user = new UserMessage("what do you recommend");
        Message assistant = new AssistantMessage("try the yirgacheffe");
        when(sessionStore.history(null, "s1")).thenReturn(List.of(user, assistant));

        ResponseEntity<ApiResponse<List<ChatMessageResponse>>> response = controller.history("s1", null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getData())
                .extracting(ChatMessageResponse::getRole)
                .containsExactly("user", "assistant");
    }

    @Test
    void historyIsEmptyWhenTheSessionHasExpired() {
        chatbotOn();
        when(sessionStore.history(null, "gone")).thenReturn(List.of());

        ResponseEntity<ApiResponse<List<ChatMessageResponse>>> response = controller.history("gone", null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getData()).isEmpty();
    }

    // --- DELETE /api/ai/chat/session --------------------------------------------------------

    @Test
    void clearIsUnavailableWhileTheChatbotIsOff() {
        chatbotOff();

        assertThatThrownBy(() -> controller.clear("s1", null))
                .isInstanceOf(AiUnavailableException.class);
    }

    @Test
    void clearDoesNotTouchTheStoreWhileTheChatbotIsOff() {
        chatbotOff();

        assertThatThrownBy(() -> controller.clear("s1", null))
                .isInstanceOf(AiUnavailableException.class);

        verify(sessionStore, never()).clear(any(), anyString());
    }

    @Test
    void clearIsUnavailableWhileAiIsOffEntirely() {
        lenient().when(properties.isEnabled()).thenReturn(false);
        lenient().when(properties.isChatbotEnabled()).thenReturn(true);

        assertThatThrownBy(() -> controller.clear("s1", null))
                .isInstanceOf(AiUnavailableException.class);
    }

    @Test
    void clearForgetsTheSessionWhenTheChatbotIsOn() {
        chatbotOn();

        ResponseEntity<ApiResponse<Void>> response = controller.clear("s1", null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(sessionStore).clear(null, "s1");
    }

    // --- POST /api/ai/chat/cart/confirm and /cart/cancel ------------------------------------

    @Test
    void cartConfirmIsUnavailableWhileTheChatbotIsOff() {
        chatbotOff();

        assertThatThrownBy(() -> controller.confirmCart(decisionRequest(), null))
                .isInstanceOf(AiUnavailableException.class);
        verifyNoInteractions(cartProposalService);
    }

    @Test
    void cartCancelIsUnavailableWhileAiIsOffEntirely() {
        lenient().when(properties.isEnabled()).thenReturn(false);
        lenient().when(properties.isChatbotEnabled()).thenReturn(true);

        assertThatThrownBy(() -> controller.cancelCart(decisionRequest(), null))
                .isInstanceOf(AiUnavailableException.class);
        verifyNoInteractions(cartProposalService);
    }

    @Test
    void cartConfirmDelegatesWhenBothFlagsAreOn() {
        chatbotOn();
        CartConfirmationResponse confirmation = CartConfirmationResponse.builder()
                .proposalId("p1").status("CONFIRMED").channel(CartConfirmationChannel.GUEST_LOCAL)
                .action(CartActionResponse.builder().variantId(10L).quantity(2).build())
                .build();
        when(cartProposalService.confirm("p1", "s1", null, null)).thenReturn(confirmation);

        ResponseEntity<ApiResponse<CartConfirmationResponse>> response =
                controller.confirmCart(decisionRequest(), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getData().getChannel()).isEqualTo(CartConfirmationChannel.GUEST_LOCAL);
        verify(cartProposalService).confirm("p1", "s1", null, null);
    }

    @Test
    void cartCancelDelegatesWhenBothFlagsAreOn() {
        chatbotOn();

        ResponseEntity<ApiResponse<Void>> response = controller.cancelCart(decisionRequest(), null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(cartProposalService).cancel("p1", "s1", null);
    }

    @Test
    void noEndpointTouchesACollaboratorWhileTheChatbotIsOff() {
        chatbotOff();

        assertThatThrownBy(() -> controller.stream(chatRequest(), null, httpRequest))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> controller.history("s1", null)).isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> controller.clear("s1", null)).isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> controller.confirmCart(decisionRequest(), null))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> controller.cancelCart(decisionRequest(), null))
                .isInstanceOf(AiUnavailableException.class);

        verifyNoInteractions(aiChatService, sessionStore, cartProposalService, rateLimiterService);
    }
}
