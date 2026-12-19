package com.nocteon.nocteon_api.cloudinary;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.unit.DataSize;

/**
 * Guards the multipart limits against drifting below the video limit enforced in
 * {@code CloudinaryService}: when max-file-size was 20MB, videos between 20MB and
 * the documented 100MB cap could never reach the service at all.
 */
class UploadLimitConfigTest {

    private static final long VIDEO_LIMIT_BYTES = 100L * 1024 * 1024;

    private static PropertySource<?> applicationProperties() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yaml"));
        assertThat(sources).as("application.yaml must load").isNotEmpty();
        return sources.get(0);
    }

    @Test
    void multipartAllowsTheFullVideoLimitAndLeavesRequestHeadroom() throws IOException {
        PropertySource<?> properties = applicationProperties();

        DataSize maxFileSize = DataSize.parse(
                String.valueOf(properties.getProperty("spring.servlet.multipart.max-file-size")));
        DataSize maxRequestSize = DataSize.parse(
                String.valueOf(properties.getProperty("spring.servlet.multipart.max-request-size")));

        assertThat(maxFileSize.toBytes())
                .as("a single video up to the 100MB service cap must pass multipart parsing")
                .isGreaterThanOrEqualTo(VIDEO_LIMIT_BYTES);
        assertThat(maxRequestSize.toBytes())
                .as("the request limit needs headroom above one file for multipart boundaries/form fields")
                .isGreaterThan(maxFileSize.toBytes());
    }
}
