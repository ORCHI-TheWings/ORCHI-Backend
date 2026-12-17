package com.thewings.orci.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** Unit tests for {@link RetentionProperties} and {@link OpsProperties} binding and validation. */
class OpsPropertiesTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner().withUserConfiguration(PropsConfig.class);

  @Test
  void defaultsMatchSpecification() {
    contextRunner.run(
        context -> {
          assertThat(context).hasNotFailed();
          RetentionProperties retention = context.getBean(RetentionProperties.class);
          OpsProperties ops = context.getBean(OpsProperties.class);
          assertThat(retention.period()).isEqualTo(Duration.ofDays(14));
          assertThat(ops.schedulingEnabled()).isTrue();
          assertThat(ops.staleSessionInterval()).isEqualTo(Duration.ofMinutes(10));
          assertThat(ops.retentionInterval()).isEqualTo(Duration.ofHours(24));
        });
  }

  @Test
  void rejectsNonPositiveRetentionPeriod() {
    contextRunner
        .withPropertyValues("orci.retention.period=0s")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void rejectsNonPositiveSchedulerIntervals() {
    contextRunner
        .withPropertyValues("orci.ops.stale-session-interval=0s")
        .run(context -> assertThat(context).hasFailed());
    contextRunner
        .withPropertyValues("orci.ops.retention-interval=-1m")
        .run(context -> assertThat(context).hasFailed());
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties({RetentionProperties.class, OpsProperties.class})
  static class PropsConfig {}
}
