package com.thewings.orchi.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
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
 * The main {@code application.yml} has no default storage credentials: without {@code
 * STORAGE_ACCESS_KEY} and {@code STORAGE_SECRET_KEY}, {@link StorageProperties} fails to bind and
 * the application does not start.
 */
class StorageCredentialsRequiredTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withInitializer(StorageCredentialsRequiredTest::useOnlyMainApplicationYaml)
          .withUserConfiguration(StorageSettings.class);

  @EnableConfigurationProperties(StorageProperties.class)
  static class StorageSettings {}

  @Test
  void doesNotStartWithoutStorageCredentials() {
    runner.run(
        context ->
            assertThat(violations(context))
                .containsExactlyInAnyOrder("accessKey:NotBlank", "secretKey:NotBlank"));
  }

  @Test
  void doesNotStartWithBlankStorageCredentials() {
    runner
        .withPropertyValues("STORAGE_ACCESS_KEY=   ", "STORAGE_SECRET_KEY=   ")
        .run(
            context ->
                assertThat(violations(context))
                    .containsExactlyInAnyOrder("accessKey:NotBlank", "secretKey:NotBlank"));
  }

  @Test
  void startsWhenBothStorageCredentialsAreProvided() {
    runner
        .withPropertyValues(
            "STORAGE_ACCESS_KEY=deploy-user", "STORAGE_SECRET_KEY=deploy-secret-key")
        .run(
            context -> {
              assertThat(context).hasNotFailed();
              StorageProperties props = context.getBean(StorageProperties.class);
              assertThat(props.accessKey()).isEqualTo("deploy-user");
              assertThat(props.secretKey()).isEqualTo("deploy-secret-key");
            });
  }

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
