package com.nocteon.nocteon_api.ai.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.nocteon.nocteon_api.ai.config.AiProperties;
import com.nocteon.nocteon_api.ai.dto.event.AiChatStreamEvent;
import com.nocteon.nocteon_api.ai.service.AiChatService;
import com.nocteon.nocteon_api.ai.service.AiChatSessionStore;
import com.nocteon.nocteon_api.cart.proposal.CartProposalService;
import com.nocteon.nocteon_api.common.ratelimit.RateLimiterService;
import com.nocteon.nocteon_api.common.util.ClientIpResolver;

import reactor.core.Disposable;

class AiChatControllerFailureEventsTest {

    private final AiChatService aiChatService = mock(AiChatService.class);
    private final AiChatSessionStore sessionStore = mock(AiChatSessionStore.class);
    private final CartProposalService cartProposalService = mock(CartProposalService.class);
    private final AiProperties properties = new AiProperties();
    private final RateLimiterService rateLimiterService = mock(RateLimiterService.class);
    private final ClientIpResolver clientIpResolver = mock(ClientIpResolver.class);
    private final MessageSource messageSource = mock(MessageSource.class);

    private AiChatController controller;

    @BeforeEach
    void setUp() {
        controller = new AiChatController(aiChatService, sessionStore, cartProposalService,
                properties, rateLimiterService, clientIpResolver, messageSource);
    }

    @Test
    void timeoutDisposesUpstreamAndSendsLocalizedErrorThenDone() {
        when(messageSource.getMessage(eq("ai.chat.timeout"), isNull(), any(String.class), any(Locale.class)))
                .thenReturn("Timed out");
        CapturingEmitter emitter = new CapturingEmitter();
        Disposable subscription = mock(Disposable.class);

        controller.handleTimeout(emitter, subscription, "s1");

        verify(subscription).dispose();
        assertThat(emitter.completed).isTrue();
        assertThat(emitter.payloads).contains(
                new AiChatStreamEvent.StreamError("AI_TIMEOUT", "Timed out"),
                new AiChatStreamEvent.Done("s1", "error"));
        assertThat(String.join(" ", emitter.names())).contains("event:error").contains("event:done");
    }

    @Test
    void subscriptionErrorSendsLocalizedErrorThenDoneAndCompletes() {
        when(messageSource.getMessage(eq("ai.chat.unavailable"), isNull(), any(String.class), any(Locale.class)))
                .thenReturn("Unavailable");
        CapturingEmitter emitter = new CapturingEmitter();

        controller.handleStreamError(emitter, "s2", new RuntimeException("stream broke"));

        assertThat(emitter.completed).isTrue();
        assertThat(emitter.payloads).contains(
                new AiChatStreamEvent.StreamError("AI_UNAVAILABLE", "Unavailable"),
                new AiChatStreamEvent.Done("s2", "error"));
    }

    /** Captures SSE payloads without a servlet container. */
    private static class CapturingEmitter extends SseEmitter {
        final List<Object> sent = new ArrayList<>();
        final List<Object> payloads = new ArrayList<>();
        boolean completed;

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            for (ResponseBodyEmitter.DataWithMediaType item : builder.build()) {
                sent.add(item.getData());
                Object data = item.getData();
                if (data instanceof AiChatStreamEvent) {
                    payloads.add(data);
                }
            }
        }

        @Override
        public void complete() {
            completed = true;
        }

        List<String> names() {
            return sent.stream().map(String::valueOf).toList();
        }
    }
}
