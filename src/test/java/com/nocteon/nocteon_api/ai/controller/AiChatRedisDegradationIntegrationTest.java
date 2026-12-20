package com.nocteon.nocteon_api.ai.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingChatOptions;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.ai.service.AiChatSessionStore;
import com.nocteon.nocteon_api.cart.proposal.CartProposalStore;
import com.nocteon.nocteon_api.cart.proposal.CartProposalUnavailableException;
import com.nocteon.nocteon_api.common.ratelimit.RateLimiterService;
import com.nocteon.nocteon_api.support.TestJwtKeys;

import reactor.core.publisher.Flux;

@SpringBootTest(classes = NocteonApiApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AiChatRedisDegradationIntegrationTest {

    private static final String SID = "33333333-3333-3333-3333-333333333333";

    @LocalServerPort private int port;

    @MockitoBean private ChatModel chatModel;
    @MockitoBean private AiChatSessionStore sessionStore;
    @MockitoBean private RateLimiterService rateLimiterService;
    @MockitoBean private CartProposalStore cartProposalStore;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @BeforeEach
    void setUp() {
        when(chatModel.getOptions())
                .thenReturn(DefaultToolCallingChatOptions.builder().build());
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(new org.springframework.ai.chat.model.ChatResponse(
                List.of(new Generation(new AssistantMessage("Hello"))))));
        when(rateLimiterService.tryConsumeGeneral(anyString())).thenReturn(true);
        when(rateLimiterService.tryConsumeChat(anyString()))
                .thenThrow(new RedisConnectionFailureException("redis down"));
        when(sessionStore.history(any(), anyString()))
                .thenThrow(new RedisConnectionFailureException("redis down"));
        doThrow(new RedisConnectionFailureException("redis down"))
                .when(sessionStore).append(any(), anyString(), anyString(), anyString());
        when(cartProposalStore.removeIf(anyString(), any()))
                .thenThrow(new CartProposalUnavailableException());
    }

    private HttpResponse<String> post(String path, String json) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    @Test
    void redisOutageStillStreamsTextAndDone() throws Exception {
        HttpResponse<String> response = post("/api/ai/chat/stream",
                "{\"message\":\"hi\",\"sessionId\":\"" + SID + "\",\"locale\":\"en\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("text/event-stream");
        assertThat(response.body())
                .contains("event:text.delta")
                .contains("\"delta\":\"Hello\"")
                .contains("event:done")
                .contains("\"finishReason\":\"stop\"");
    }

    @Test
    void redisOutageReturnsLocalized503ForCartConfirm() throws Exception {
        HttpResponse<String> response = post("/api/ai/chat/cart/confirm",
                "{\"sessionId\":\"s1\",\"proposalId\":\"p1\"}");

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("\"success\":false").contains("CART_PROPOSAL_UNAVAILABLE");
    }
}
