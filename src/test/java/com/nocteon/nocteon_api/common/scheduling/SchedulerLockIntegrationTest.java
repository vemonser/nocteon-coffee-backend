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
            assertThat(lock.tryAcquire(name, Duration.ofMinutes(1))).isTrue();
            assertThat(lock.tryAcquire(name, Duration.ofMinutes(1))).isFalse();

            lock.release(name);
            assertThat(lock.tryAcquire(name, Duration.ofMinutes(1))).isTrue();
        } finally {
            jdbcTemplate.update("delete from scheduler_locks where name = ?", name);
        }
    }
}
