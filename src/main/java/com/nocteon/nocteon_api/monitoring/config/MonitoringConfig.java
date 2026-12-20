package com.nocteon.nocteon_api.monitoring.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(MonitoringProperties.class)
public class MonitoringConfig {
}
