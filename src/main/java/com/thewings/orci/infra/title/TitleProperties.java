package com.thewings.orci.infra.title;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

/**
 * Title recognition API of the AI server, {@code orci.title.*} (AI integration specification §3.4,
 * §5.7).
 *
 * <p>Recognition is off while {@code endpoint} is blank, the default: the application starts
 * without an AI server and answers title requests with {@code 503}.
 *
 * @param endpoint base address of the API without a path, for example {@code
 *     https://title.<domain>}; blank switches recognition off
 * @param token the bearer token the AI server expects ({@code ORCHI_TITLE_TOKEN} there); required
 *     when {@code endpoint} is set
 * @param timeout how long to wait for the connection and for the answer (default {@code 10s})
 */
@Validated
@ConfigurationProperties("orci.title")
public record TitleProperties(
    String endpoint, String token, @DefaultValue("10s") @NotNull Duration timeout) {

  /** Returns whether an endpoint is configured. */
  public boolean enabled() {
    return StringUtils.hasText(endpoint);
  }

  /** Validates that a token comes with the endpoint. */
  @AssertTrue(message = "token is required when endpoint is set")
  public boolean isTokenPresentWhenEnabled() {
    return !enabled() || StringUtils.hasText(token);
  }

  /** Validates that {@code timeout} is strictly positive. */
  @AssertTrue(message = "timeout must be positive")
  public boolean isTimeoutPositive() {
    return timeout == null || (!timeout.isZero() && !timeout.isNegative());
  }
}
