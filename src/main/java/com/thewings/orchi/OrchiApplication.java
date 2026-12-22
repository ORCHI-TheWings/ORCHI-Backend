package com.thewings.orchi;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Entry point of the ORCHI backend API.
 *
 * <p>Excludes {@code UserDetailsServiceAutoConfiguration} because authentication is token based;
 * the auto-configured in-memory user (and its "generated security password" log) is unused.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class OrchiApplication {

  /** Starts the application. */
  public static void main(String[] args) {
    SpringApplication.run(OrchiApplication.class, args);
  }
}
