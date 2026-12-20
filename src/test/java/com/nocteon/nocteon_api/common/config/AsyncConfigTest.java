package com.nocteon.nocteon_api.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.ThreadPoolExecutor;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class AsyncConfigTest {

    @Test
    void aFullQueueRunsTheTaskOnTheCallerInsteadOfFailingTheRequest() {
        AsyncConfig config = new AsyncConfig();

        assertThat(rejectionPolicyOf(config.emailTaskExecutor()))
                .isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);
        assertThat(rejectionPolicyOf(config.notificationTaskExecutor()))
                .isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy.class);
        assertThat(rejectionPolicyOf(config.alertTaskExecutor()))
                .isInstanceOf(ThreadPoolExecutor.AbortPolicy.class);
    }

    private static Object rejectionPolicyOf(Object executor) {
        return ((ThreadPoolTaskExecutor) executor).getThreadPoolExecutor()
                .getRejectedExecutionHandler();
    }
}
