package com.nocteon.nocteon_api.common.scheduling;

import java.time.Duration;
import java.util.List;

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
 */
@Component
@RequiredArgsConstructor
public class SchedulerLock {

    private final JdbcTemplate jdbcTemplate;

    /**
     * Take the lease, or report that somebody else holds it.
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
    public boolean tryAcquire(String name, Duration lease) {
        List<String> acquired = jdbcTemplate.queryForList(
                "insert into scheduler_locks (name, locked_until) "
                        + "values (?, now() + (? || ' seconds')::interval) "
                        + "on conflict (name) do update "
                        + "set locked_until = excluded.locked_until "
                        + "where scheduler_locks.locked_until < now() "
                        + "returning name",
                String.class, name, String.valueOf(lease.toSeconds()));
        return !acquired.isEmpty();
    }

    /** Give the lease back immediately; the next tick may run on any instance. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void release(String name) {
        jdbcTemplate.update(
                "update scheduler_locks set locked_until = now() where name = ?", name);
    }
}
