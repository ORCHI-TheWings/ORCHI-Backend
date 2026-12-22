package com.thewings.orchi.common.time;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides the application {@link Clock}.
 *
 * <p>Services read the current time from this bean, never from {@code Instant.now()}, so tests can
 * replace it with a fixed clock.
 */
@Configuration(proxyBeanMethods = false)
public class TimeConfig {

  /** Returns the UTC system clock. */
  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }
}
