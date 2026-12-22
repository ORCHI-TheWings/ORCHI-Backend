package com.thewings.orchi.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.thewings.orchi.security.JwtProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.validation.FieldError;

/**
 * The main {@code application.yml} has no JWT secret: without a {@code JWT_SECRET} of at least 32
 * bytes the token settings fail to bind and the application does not start.
 */
class JwtSecretRequiredTest {

  /** Binds {@code orchi.jwt.*} the way the application does, from the main application.yml only. */
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withInitializer(JwtSecretRequiredTest::useOnlyMainApplicationYaml)
          .withUserConfiguration(TokenSettings.class);

  @EnableConfigurationProperties(JwtProperties.class)
  static class TokenSettings {}

  @Test
  void doesNotStartWithoutSecret() {
    runner.run(
        context ->
            assertThat(violations(context))
                .containsExactlyInAnyOrder("secret:NotBlank", "secret:MinUtf8Bytes"));
  }

  @Test
  void doesNotStartWithBlankOrShortSecret() {
    runner
        .withPropertyValues("JWT_SECRET=   ")
        .run(
            context ->
                assertThat(violations(context))
                    .containsExactlyInAnyOrder("secret:NotBlank", "secret:MinUtf8Bytes"));
    runner
        .withPropertyValues("JWT_SECRET=" + "k".repeat(JwtProperties.MIN_SECRET_BYTES - 1))
        .run(context -> assertThat(violations(context)).containsExactly("secret:MinUtf8Bytes"));
  }

  @Test
  void startsWithSecretOfThirtyTwoBytes() {
    String secret = "k".repeat(JwtProperties.MIN_SECRET_BYTES);
    runner
        .withPropertyValues("JWT_SECRET=" + secret)
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              JwtProperties properties = context.getBean(JwtProperties.class);
              assertThat(properties.secret()).isEqualTo(secret);
              assertThat(properties.accessTtl()).isEqualTo(Duration.ofMinutes(15));
              assertThat(properties.refreshTtl()).isEqualTo(Duration.ofDays(30));
            });
  }

  /**
   * Replaces the environment of the context with the main application.yml, so that neither the test
   * configuration nor a {@code JWT_SECRET} of the machine running the test applies.
   */
  private static void useOnlyMainApplicationYaml(ConfigurableApplicationContext context) {
    MutablePropertySources sources = context.getEnvironment().getPropertySources();
    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
    try {
      new YamlPropertySourceLoader()
          .load("main application.yml", new ClassPathResource("application.yml"))
          .forEach(sources::addLast);
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
  }

  /** Returns the {@code field:constraint} pairs of {@code orchi.jwt} that failed the startup. */
  private static List<String> violations(AssertableApplicationContext context) {
    assertThat(context).hasFailed();
    assertThat(context.getStartupFailure()).rootCause().isInstanceOf(BindValidationException.class);
    Throwable cause = context.getStartupFailure();
    while (!(cause instanceof BindValidationException)) {
      cause = cause.getCause();
    }
    return ((BindValidationException) cause)
        .getValidationErrors().getAllErrors().stream()
            .map(error -> ((FieldError) error).getField() + ":" + error.getCode())
            .toList();
  }
}
