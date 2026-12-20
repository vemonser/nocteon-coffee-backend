package com.nocteon.nocteon_api.ai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class AiChatSessionStoreTest {

    private static final String SESSION_ID = "s1";
    private static final long USER_ID = 7L;
    private static final Duration TTL = Duration.ofMinutes(30);

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ListOperations<String, String> listOperations;

    private AiChatSessionStore store;

    @BeforeEach
    void setUp() {
        store = new AiChatSessionStore(redisTemplate, JsonMapper.builder().build());
    }

    private void givenListOps() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
    }

    // --- append ---------------------------------------------------------------------

    @Test
    void appendStoresBothHalvesOfTheTurnUnderOwnerScopedKey() {
        givenListOps();

        store.append(USER_ID, SESSION_ID, "recommend something", "Try Yirgacheffe");

        ArgumentCaptor<List<String>> pushed = ArgumentCaptor.forClass(List.class);
        verify(listOperations).rightPushAll(eq("ai:chat:user:7:s1"), pushed.capture());

        assertThat(pushed.getValue()).hasSize(2);
    }

    @Test
    void guestHistoryUsesGuestNamespace() {
        givenListOps();

        store.append(null, SESSION_ID, "hi", "hello");

        verify(listOperations).rightPushAll(eq("ai:chat:guest:s1"), anyList());
    }

    @Test
    void appendRefreshesTheThirtyMinuteExpiry() {
        givenListOps();

        store.append(USER_ID, SESSION_ID, "hi", "hello");

        verify(redisTemplate).expire(eq("ai:chat:user:7:s1"), eq(TTL));
    }

    @Test
    void appendTrimsTheListSoAConversationCannotGrowWithoutBound() {
        givenListOps();

        store.append(USER_ID, SESSION_ID, "hi", "hello");

        verify(listOperations).trim(eq("ai:chat:user:7:s1"), any(Long.class), any(Long.class));
    }

    @Test
    void appendDoesNotThrowWhenRedisIsDown() {
        when(redisTemplate.opsForList())
                .thenThrow(new RedisConnectionFailureException("connection refused"));

        assertThatCode(() -> store.append(USER_ID, SESSION_ID, "hi", "hello"))
                .doesNotThrowAnyException();
    }

    @Test
    void appendDoesNotThrowWhenTheWriteFails() {
        givenListOps();
        doThrow(new RedisConnectionFailureException("connection refused"))
                .when(listOperations).rightPushAll(anyString(), anyList());

        assertThatCode(() -> store.append(USER_ID, SESSION_ID, "hi", "hello"))
                .doesNotThrowAnyException();
    }

    @Test
    void appendIgnoresABlankSessionId() {
        store.append(USER_ID, "  ", "hi", "hello");

        verify(redisTemplate, never()).opsForList();
    }

    // --- history ---------------------------------------------------------------------

    @Test
    void historyReadsOnlyTheOwnersKey() {
        givenListOps();
        String ownEntry = "{\"role\":\"user\",\"content\":\"mine\"}";
        when(listOperations.range(eq("ai:chat:user:7:s1"), any(Long.class), any(Long.class)))
                .thenReturn(List.of(ownEntry));
        when(listOperations.range(eq("ai:chat:user:8:s1"), any(Long.class), any(Long.class)))
                .thenReturn(List.of());
        when(listOperations.range(eq("ai:chat:guest:s1"), any(Long.class), any(Long.class)))
                .thenReturn(List.of());

        assertThat(store.history(USER_ID, SESSION_ID)).hasSize(1);
        assertThat(store.history(8L, SESSION_ID)).isEmpty();
        assertThat(store.history(null, SESSION_ID)).isEmpty();
        verify(listOperations).range(eq("ai:chat:user:7:s1"), any(Long.class), any(Long.class));
        verify(listOperations).range(eq("ai:chat:user:8:s1"), any(Long.class), any(Long.class));
        verify(listOperations).range(eq("ai:chat:guest:s1"), any(Long.class), any(Long.class));
    }

    @Test
    void historyReturnsNothingWhenRedisIsDown() {
        when(redisTemplate.opsForList())
                .thenThrow(new RedisConnectionFailureException("connection refused"));

        assertThat(store.history(USER_ID, SESSION_ID)).isEmpty();
    }

    @Test
    void historyReturnsNothingForABlankSessionId() {
        assertThat(store.history(USER_ID, "")).isEmpty();

        verify(redisTemplate, never()).opsForList();
    }

    @Test
    void historySurvivesAnEntryItCannotParse() {
        givenListOps();
        when(listOperations.range(anyString(), any(Long.class), any(Long.class)))
                .thenReturn(List.of("{\"role\":\"user\",\"content\":\"hi\"}", "{not json"));

        assertThat(store.history(USER_ID, SESSION_ID)).hasSize(1);
    }

    @Test
    void historyCapsHowManyTurnsAreReplayedIntoThePrompt() {
        givenListOps();
        String entry = "{\"role\":\"user\",\"content\":\"hi\"}";
        when(listOperations.range(anyString(), any(Long.class), any(Long.class)))
                .thenReturn(java.util.stream.IntStream.range(0, 500)
                        .mapToObj(i -> entry)
                        .toList());

        assertThat(store.history(USER_ID, SESSION_ID))
                .hasSizeLessThanOrEqualTo(AiChatSessionStore.MAX_REPLAYED_MESSAGES);
    }

    // --- clear -----------------------------------------------------------------------

    @Test
    void clearDeletesOnlyTheOwnersSessionKey() {
        store.clear(USER_ID, SESSION_ID);

        verify(redisTemplate).delete("ai:chat:user:7:s1");
    }

    @Test
    void clearForGuestUsesGuestNamespace() {
        store.clear(null, SESSION_ID);

        verify(redisTemplate).delete("ai:chat:guest:s1");
    }

    @Test
    void clearDoesNotThrowWhenRedisIsDown() {
        when(redisTemplate.delete(anyString()))
                .thenThrow(new RedisConnectionFailureException("connection refused"));

        assertThatCode(() -> store.clear(USER_ID, SESSION_ID)).doesNotThrowAnyException();
    }

    @Test
    void clearIgnoresABlankSessionId() {
        store.clear(USER_ID, null);

        verify(redisTemplate, never()).delete(anyString());
    }
}
