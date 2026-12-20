package com.nocteon.nocteon_api.ai.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.ai.service.AiChatSessionStore;
import com.nocteon.nocteon_api.auth.entity.User;
import com.nocteon.nocteon_api.auth.enums.Provider;
import com.nocteon.nocteon_api.auth.repository.UserRepository;
import com.nocteon.nocteon_api.auth.security.JwtService;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;
import com.nocteon.nocteon_api.support.TestJwtKeys;

@SpringBootTest(classes = NocteonApiApplication.class)
@AutoConfigureMockMvc
class AiChatSessionOwnershipIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private AiChatSessionStore sessionStore;
    @Autowired private JwtService jwtService;
    @Autowired private UserRepository userRepository;

    @MockitoBean private ChatModel chatModel;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private String sessionId;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @BeforeEach
    void setUp() {
        sessionId = "shared-" + UUID.randomUUID();
        sessionStore.append(1L, sessionId, "secret from user one", "reply for user one");
        sessionStore.append(2L, sessionId, "secret from user two", "reply for user two");
        sessionStore.append(null, sessionId, "secret from guest", "reply for guest");
    }

    @AfterEach
    void tearDown() {
        sessionStore.clear(1L, sessionId);
        sessionStore.clear(2L, sessionId);
        sessionStore.clear(null, sessionId);
    }

    private static UserPrincipal principal(long id) {
        return UserPrincipal.create(User.builder()
                .id(id).role("CUSTOMER").email("user" + id + "@example.test").username("user" + id).build());
    }

    private JsonNode history(String sid, UserPrincipal principal) throws Exception {
        var request = get("/api/ai/chat/history").param("sessionId", sid);
        if (principal != null) {
            request.with(user(principal));
        }
        MvcResult result = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
    }

    @Test
    void historyReturnsOnlyTheCallersOwnTranscript() throws Exception {
        JsonNode userOne = history(sessionId, principal(1L));
        assertThat(userOne.toString()).contains("secret from user one")
                .doesNotContain("secret from user two")
                .doesNotContain("secret from guest");

        JsonNode userTwo = history(sessionId, principal(2L));
        assertThat(userTwo.toString()).contains("secret from user two")
                .doesNotContain("secret from user one");

        JsonNode guest = history(sessionId, null);
        assertThat(guest.toString()).contains("secret from guest")
                .doesNotContain("secret from user one")
                .doesNotContain("secret from user two");
    }

    @Test
    void historyWithRealBearerTokenResolvesOwnerScope() throws Exception {
        String sid = "bearer-" + UUID.randomUUID();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User user = userRepository.save(User.builder()
                .username("chat-bearer-" + suffix)
                .email("chat-bearer-" + suffix + "@example.test")
                .password("x")
                .provider(Provider.LOCAL)
                .role("CUSTOMER")
                .enabled(true)
                .isActive(true)
                .build());
        try {
            String token = jwtService.generateAccessToken(UserPrincipal.create(user));
            sessionStore.append(user.getId(), sid, "bearer secret", "reply");

            mockMvc.perform(get("/api/ai/chat/history")
                            .param("sessionId", sid)
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].content").value("bearer secret"));

            mockMvc.perform(get("/api/ai/chat/history").param("sessionId", sid))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").isEmpty());
        } finally {
            sessionStore.clear(user.getId(), sid);
            userRepository.deleteById(user.getId());
        }
    }

    @Test
    void deleteOnlyClearsTheCallersOwnTranscript() throws Exception {
        mockMvc.perform(delete("/api/ai/chat/session")
                        .param("sessionId", sessionId)
                        .with(user(principal(2L))))
                .andExpect(status().isOk());

        assertThat(history(sessionId, principal(2L))).isEmpty();
        assertThat(history(sessionId, principal(1L)).toString()).contains("secret from user one");
        assertThat(history(sessionId, null).toString()).contains("secret from guest");
    }
}
