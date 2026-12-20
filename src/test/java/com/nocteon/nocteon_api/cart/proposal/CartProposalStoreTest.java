package com.nocteon.nocteon_api.cart.proposal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class CartProposalStoreTest {

    private static final String KEY = "ai:cart:proposal:p1";

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;

    private JsonMapper mapper;
    private CartProposalStore store;

    @BeforeEach
    void setUp() {
        mapper = JsonMapper.builder().build();
        store = new CartProposalStore(redisTemplate, mapper);
    }

    private PendingCartProposal proposal() {
        return new PendingCartProposal("p1", "s1", null, "turn-1", 10L, 2, "brazil-mogiana",
                "Brazil Mogiana", "Weight: 250g", new BigDecimal("120.00"), new BigDecimal("240.00"),
                Instant.parse("2026-12-20T22:00:00Z"));
    }

    @Test
    void saveWritesJsonWithTenMinuteTtl() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        store.save(proposal());

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(valueOperations).set(eq(KEY), json.capture(), eq(Duration.ofMinutes(10)));
        assertThat(CartProposalStore.TTL).isEqualTo(Duration.ofMinutes(10));
        assertThat(json.getValue())
                .contains("\"proposalId\":\"p1\"")
                .contains("\"sessionId\":\"s1\"")
                .contains("\"variantId\":10");
    }

    @Test
    void consumeUsesAtomicGetAndDeleteAndParses() throws Exception {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.getAndDelete(KEY)).thenReturn(mapper.writeValueAsString(proposal()));

        Optional<PendingCartProposal> result = store.consume("p1");

        assertThat(result).contains(proposal());
        verify(valueOperations).getAndDelete(KEY);
    }

    @Test
    void consumeReturnsEmptyWhenMissingOrMalformed() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.getAndDelete(KEY)).thenReturn(null);

        assertThat(store.consume("p1")).isEmpty();

        when(valueOperations.getAndDelete(KEY)).thenReturn("{not json");
        assertThat(store.consume("p1")).isEmpty();
    }

    @Test
    void findReadsAndParses() throws Exception {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        String json = mapper.writeValueAsString(proposal());
        when(valueOperations.get(KEY)).thenReturn(json);

        assertThat(store.find("p1")).contains(proposal());

        when(valueOperations.get(KEY)).thenReturn("{bad");
        assertThat(store.find("p1")).isEmpty();
    }

    @Test
    void deleteRemovesTheKey() {
        store.delete("p1");

        verify(redisTemplate).delete(KEY);
    }

    @Test
    void blankKeysNeverTouchRedis() {
        assertThat(store.consume(" ")).isEmpty();
        assertThat(store.find("")).isEmpty();
        assertThatCode(() -> store.delete("  ")).doesNotThrowAnyException();

        verify(redisTemplate, never()).opsForValue();
        verify(redisTemplate, never()).delete(anyString());
    }

    @Test
    void saveRedisFailureThrowsUnavailableException() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        doThrow(new RedisConnectionFailureException("redis down"))
                .when(valueOperations).set(anyString(), anyString(), any(Duration.class));

        assertThatThrownBy(() -> store.save(proposal()))
                .isInstanceOf(CartProposalUnavailableException.class);
    }

    @Test
    void readFailuresThrowUnavailableException() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.getAndDelete(KEY)).thenThrow(new RedisConnectionFailureException("redis down"));
        assertThatThrownBy(() -> store.consume("p1"))
                .isInstanceOf(CartProposalUnavailableException.class);

        when(valueOperations.get(KEY)).thenThrow(new RedisConnectionFailureException("redis down"));
        assertThatThrownBy(() -> store.find("p1"))
                .isInstanceOf(CartProposalUnavailableException.class);

        when(redisTemplate.delete(KEY)).thenThrow(new RedisConnectionFailureException("redis down"));
        assertThatThrownBy(() -> store.delete("p1"))
                .isInstanceOf(CartProposalUnavailableException.class);
    }
}
