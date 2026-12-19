package com.nocteon.nocteon_api.common.scheduling;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/**
 * One lease per scheduled job, held in the database.
 *
 * <p>{@code @Scheduled} runs on every instance. A job that sends mail, expires
 * orders or reindexes the catalog therefore does its work N times when the
 * service is scaled to N instances. The lease is a single row: the first
 * caller takes it, the others see a live {@code locked_until} and skip the
 * tick. The lease expires on its own if the holder dies, so a crash does not
 * wedge the job forever.
 *
 * <p>Each acquisition carries a fresh {@code owner} token and returns it. Only
 * that token can release the lease, so an instance whose lease expired while it
 * was paused/stalled cannot clear a lease a newer instance has since taken.
 */
@Component
@RequiredArgsConstructor
public class SchedulerLock {

    private final JdbcTemplate jdbcTemplate;

    /**
     * Take the lease and return its owner token, or {@code null} if somebody
     * else holds it.
     *
     * <p>The {@code ON CONFLICT ... WHERE locked_until < now()} is the whole
     * race: PostgreSQL serialises the conflicting update, so exactly one caller
     * gets a returned row.
     *
     * <p>The new transaction commits the lease immediately, so a job that is
     * itself {@code @Transactional} cannot hold the lock row uncommitted and
     * let a second instance re-acquire it.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String tryAcquire(String name, Duration lease) {
        String owner = UUID.randomUUID().toString();
        List<String> acquired = jdbcTemplate.queryForList(
                "insert into scheduler_locks (name, locked_until, owner) "
                        + "values (?, now() + (? || ' seconds')::interval, ?) "
                        + "on conflict (name) do update "
                        + "set locked_until = excluded.locked_until, owner = excluded.owner "
                        + "where scheduler_locks.locked_until < now() "
                        + "returning owner",
                String.class, name, String.valueOf(lease.toSeconds()), owner);
        return acquired.isEmpty() ? null : acquired.get(0);
    }

    /**
     * Give the lease back only if this caller still owns it.
     *
     * @return true when the lease was released by its owner
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean release(String name, String owner) {
        if (owner == null || owner.isBlank()) {
            return false;
        }
        return jdbcTemplate.update(
                "update scheduler_locks set locked_until = now(), owner = null "
                        + "where name = ? and owner = ?",
                name, owner) == 1;
    }
}
