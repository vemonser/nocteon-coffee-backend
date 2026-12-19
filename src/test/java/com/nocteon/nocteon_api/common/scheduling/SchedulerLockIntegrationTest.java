package com.nocteon.nocteon_api.common.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.nocteon.nocteon_api.NocteonApiApplication;
import com.nocteon.nocteon_api.support.TestJwtKeys;

@SpringBootTest(
        classes = NocteonApiApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class SchedulerLockIntegrationTest {

    @Autowired
    private SchedulerLock lock;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void jwtKeys(DynamicPropertyRegistry registry) {
        TestJwtKeys.register(registry);
    }

    @Test
    void onlyOneHolderAtATimeAndReleaseFreesIt() {
        String name = "test-" + UUID.randomUUID();
        try {
            String first = lock.tryAcquire(name, Duration.ofMinutes(1));
            assertThat(first).isNotNull();
            assertThat(lock.tryAcquire(name, Duration.ofMinutes(1))).isNull();

            assertThat(lock.release(name, first)).isTrue();
            assertThat(lock.tryAcquire(name, Duration.ofMinutes(1))).isNotNull();
        } finally {
            jdbcTemplate.update("delete from scheduler_locks where name = ?", name);
        }
    }

    @Test
    void aStaleOwnerCannotReleaseTheNewHoldersLease() {
        String name = "test-owner-" + UUID.randomUUID();
        try {
            String oldOwner = lock.tryAcquire(name, Duration.ofMinutes(1));
            assertThat(oldOwner).isNotNull();

            // Simulate the old holder stalling until its lease expires and another
            // instance legitimately taking the lock.
            jdbcTemplate.update(
                    "update scheduler_locks set locked_until = now() - interval '1 minute' where name = ?", name);
            String newOwner = lock.tryAcquire(name, Duration.ofMinutes(1));
            assertThat(newOwner).isNotNull().isNotEqualTo(oldOwner);

            assertThat(lock.release(name, oldOwner))
                    .as("the expired previous holder must not clear the new lease")
                    .isFalse();
            assertThat(lock.tryAcquire(name, Duration.ofMinutes(1)))
                    .as("the new holder still owns the lease")
                    .isNull();

            assertThat(lock.release(name, newOwner)).isTrue();
            assertThat(lock.tryAcquire(name, Duration.ofMinutes(1))).isNotNull();
        } finally {
            jdbcTemplate.update("delete from scheduler_locks where name = ?", name);
        }
    }
}
