package com.thewings.orci;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Entry point of the ORCI backend API.
 *
 * <p>Excludes {@code UserDetailsServiceAutoConfiguration} because authentication is token based;
 * the auto-configured in-memory user (and its "generated security password" log) is unused.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class OrciApplication {

  /** Starts the application. */
  public static void main(String[] args) {
    SpringApplication.run(OrciApplication.class, args);
  }
}
