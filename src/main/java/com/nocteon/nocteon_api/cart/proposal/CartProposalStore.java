package com.nocteon.nocteon_api.cart.proposal;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
@Slf4j
public class CartProposalStore {

    public static final Duration TTL = Duration.ofMinutes(10);
    private static final String KEY_PREFIX = "ai:cart:proposal:";

    /**
     * Compare-and-delete: only the caller whose validated snapshot still equals the stored value
     * can remove it. Wrong owners never delete; concurrent confirm/cancel has one winner.
     */
    private static final DefaultRedisScript<Long> DELETE_IF_UNCHANGED = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then "
                    + "return redis.call('DEL', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public void save(PendingCartProposal proposal) {
        if (proposal == null || !StringUtils.hasText(proposal.proposalId())) {
            throw new CartProposalUnavailableException();
        }
        try {
            redisTemplate.opsForValue().set(key(proposal.proposalId()), write(proposal), TTL);
            redisTemplate.opsForValue().set(
                    latestKey(proposal.userId(), proposal.sessionId()), proposal.proposalId(), TTL);
        } catch (Exception e) {
            log.warn("Could not save cart proposal: {}", e.getMessage());
            throw new CartProposalUnavailableException();
        }
    }

    public Optional<PendingCartProposal> consume(String proposalId) {
        if (!StringUtils.hasText(proposalId)) {
            return Optional.empty();
        }
        try {
            Optional<PendingCartProposal> consumed =
                    read(redisTemplate.opsForValue().getAndDelete(key(proposalId)));
            consumed.ifPresent(this::clearLatestIfMatches);
            return consumed;
        } catch (CartProposalUnavailableException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Could not consume cart proposal: {}", e.getMessage());
            throw new CartProposalUnavailableException();
        }
    }

    /**
     * Validates the stored proposal and removes it atomically only if it still matches what was
     * validated. A rejected predicate leaves the proposal untouched, so an invalid caller cannot
     * burn the owner's pending proposal.
     */
    public Optional<PendingCartProposal> removeIf(String proposalId,
            Predicate<PendingCartProposal> condition) {
        if (!StringUtils.hasText(proposalId) || condition == null) {
            return Optional.empty();
        }
        try {
            String key = key(proposalId);
            String raw = redisTemplate.opsForValue().get(key);
            if (!StringUtils.hasText(raw)) {
                return Optional.empty();
            }
            Optional<PendingCartProposal> parsed = read(raw);
            if (parsed.isEmpty() || !condition.test(parsed.get())) {
                return Optional.empty();
            }
            Long deleted = redisTemplate.execute(DELETE_IF_UNCHANGED, List.of(key), raw);
            if (deleted == null || deleted == 0L) {
                return Optional.empty();
            }
            clearLatestIfMatches(parsed.get());
            return parsed;
        } catch (Exception e) {
            log.warn("Could not remove cart proposal: {}", e.getMessage());
            throw new CartProposalUnavailableException();
        }
    }

    public Optional<String> findLatestProposalId(Long userId, String sessionId) {
        if (!StringUtils.hasText(sessionId)) {
            return Optional.empty();
        }
        try {
            String proposalId = redisTemplate.opsForValue().get(latestKey(userId, sessionId));
            return StringUtils.hasText(proposalId) ? Optional.of(proposalId.trim()) : Optional.empty();
        } catch (Exception e) {
            log.warn("Could not read latest cart proposal: {}", e.getMessage());
            throw new CartProposalUnavailableException();
        }
    }

    public void clearLatestIfMatches(PendingCartProposal proposal) {
        if (proposal == null || !StringUtils.hasText(proposal.proposalId())) {
            return;
        }
        try {
            String latestKey = latestKey(proposal.userId(), proposal.sessionId());
            String current = redisTemplate.opsForValue().get(latestKey);
            if (proposal.proposalId().equals(current)) {
                redisTemplate.delete(latestKey);
            }
        } catch (Exception e) {
            log.warn("Could not clear latest cart proposal index: {}", e.getMessage());
        }
    }

    public Optional<PendingCartProposal> find(String proposalId) {
        if (!StringUtils.hasText(proposalId)) {
            return Optional.empty();
        }
        try {
            return read(redisTemplate.opsForValue().get(key(proposalId)));
        } catch (Exception e) {
            log.warn("Could not read cart proposal: {}", e.getMessage());
            throw new CartProposalUnavailableException();
        }
    }

    public void delete(String proposalId) {
        if (!StringUtils.hasText(proposalId)) {
            return;
        }
        try {
            redisTemplate.delete(key(proposalId));
        } catch (Exception e) {
            log.warn("Could not delete cart proposal: {}", e.getMessage());
            throw new CartProposalUnavailableException();
        }
    }

    private String key(String proposalId) {
        return KEY_PREFIX + proposalId.trim();
    }

    private String latestKey(Long userId, String sessionId) {
        String owner = userId == null ? "guest:" : "user:" + userId + ":";
        return KEY_PREFIX + "latest:" + owner + sessionId.trim();
    }

    private String write(PendingCartProposal proposal) {
        try {
            return objectMapper.writeValueAsString(proposal);
        } catch (Exception e) {
            log.warn("Could not serialize cart proposal: {}", e.getMessage());
            throw new CartProposalUnavailableException();
        }
    }

    private Optional<PendingCartProposal> read(String json) {
        if (!StringUtils.hasText(json)) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(objectMapper.readValue(json, PendingCartProposal.class));
        } catch (Exception e) {
            log.warn("Ignoring unreadable cart proposal: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
