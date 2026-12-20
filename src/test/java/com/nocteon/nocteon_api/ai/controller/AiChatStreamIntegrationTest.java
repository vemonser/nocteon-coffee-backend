package com.nocteon.nocteon_api.ai.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.support.TestJwtKeys;

import reactor.core.publisher.Flux;

@SpringBootTest(classes = NocteonApiApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AiChatStreamIntegrationTest {

    private static final String SID = "22222222-2222-2222-2222-222222222222";

    @LocalServerPort private int port;
    @Autowired private StringRedisTemplate redisTemplate;

    @MockitoBean private ChatModel chatModel;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @BeforeEach
    void setUp() {
        when(chatModel.getOptions())
                .thenReturn(DefaultToolCallingChatOptions.builder().build());
        when(chatModel.stream(any(Prompt.class))).thenReturn(
                Flux.just(response("Hel"), response("lo")));
    }

    @AfterEach
    void tearDown() {
        redisTemplate.delete("ai:chat:guest:" + SID);
    }

    private static org.springframework.ai.chat.model.ChatResponse response(String text) {
        return new org.springframework.ai.chat.model.ChatResponse(
                List.of(new Generation(new AssistantMessage(text))));
    }

    private HttpResponse<String> postStream(String json) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/ai/chat/stream"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    @Test
    void postStreamReturnsSseTextDeltasAndDone() throws Exception {
        HttpResponse<String> response = postStream(
                "{\"message\":\"hi\",\"sessionId\":\"" + SID + "\",\"locale\":\"en\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
                .contains("text/event-stream");
        String body = response.body();
        assertThat(body)
                .contains("event:text.delta")
                .contains("\"delta\":\"Hel\"")
                .contains("\"delta\":\"lo\"")
                .contains("event:done")
                .contains("\"sessionId\":\"" + SID + "\"")
                .contains("\"finishReason\":\"stop\"");
        assertThat(body.indexOf("event:text.delta")).isLessThan(body.indexOf("event:done"));
        assertThat(body.indexOf("\"delta\":\"Hel\"")).isLessThan(body.indexOf("\"delta\":\"lo\""));
    }

    @Test
    void blankOrTooLongMessageIsRejectedWith400() throws Exception {
        assertThat(postStream("{\"message\":\"   \",\"sessionId\":\"s1\"}").statusCode()).isEqualTo(400);

        String tooLong = "a".repeat(2001);
        assertThat(postStream("{\"message\":\"" + tooLong + "\",\"sessionId\":\"s1\"}").statusCode())
                .isEqualTo(400);
    }

    @Test
    void providerFailureBeforeFirstTokenEmitsErrorThenDone() throws Exception {
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.error(new RuntimeException("down")));

        HttpResponse<String> response = postStream(
                "{\"message\":\"hi\",\"sessionId\":\"" + SID + "\",\"locale\":\"en\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        String body = response.body();
        assertThat(body)
                .doesNotContain("event:text.delta")
                .contains("event:error")
                .contains("\"code\":\"AI_UNAVAILABLE\"")
                .contains("event:done")
                .contains("\"finishReason\":\"error\"");
        assertThat(body.indexOf("event:error")).isLessThan(body.indexOf("event:done"));
    }

    @Test
    void midStreamFailureKeepsPartialTextAndEmitsErrorThenDone() throws Exception {
        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.concat(Flux.just(response("Hel")), Flux.error(new RuntimeException("cut"))));

        HttpResponse<String> response = postStream(
                "{\"message\":\"hi\",\"sessionId\":\"" + SID + "\",\"locale\":\"en\"}");

        assertThat(response.statusCode()).isEqualTo(200);
        String body = response.body();
        assertThat(body)
                .contains("event:text.delta")
                .contains("\"delta\":\"Hel\"")
                .contains("event:error")
                .contains("event:done")
                .contains("\"finishReason\":\"error\"");
        assertThat(body.indexOf("\"delta\":\"Hel\"")).isLessThan(body.indexOf("event:error"));
        assertThat(body.indexOf("event:error")).isLessThan(body.indexOf("event:done"));
    }
}
