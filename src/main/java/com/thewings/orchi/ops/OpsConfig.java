package com.thewings.orchi.ops;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configures {@link RetentionProperties} and {@link OpsProperties}, and registers {@link
 * OpsScheduler} unless {@code orchi.ops.scheduling-enabled=false}.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({RetentionProperties.class, OpsProperties.class})
public class OpsConfig {

  /** Registers the periodic background scheduler when scheduling is enabled. */
  @Bean
  @ConditionalOnProperty(
      prefix = "orchi.ops",
      name = "scheduling-enabled",
      havingValue = "true",
      matchIfMissing = true)
  public OpsScheduler opsScheduler(
      StaleSessionCleanupJob staleSessionCleanupJob,
      RetentionCleanupJob retentionCleanupJob,
      OpsProperties opsProperties) {
    return new OpsScheduler(
        staleSessionCleanupJob,
        retentionCleanupJob,
        opsProperties.staleSessionInitialDelay(),
        opsProperties.staleSessionInterval(),
        opsProperties.retentionInitialDelay(),
        opsProperties.retentionInterval());
  }
}
