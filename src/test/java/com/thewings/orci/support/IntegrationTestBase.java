package com.thewings.orci.support;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base class of integration tests.
 *
 * <p>Starts the whole application against a PostgreSQL 17 container (schema created by the Flyway
 * migrations and validated by Hibernate), with MockMvc and a fixed {@link Clock} at {@link #NOW}.
 * All subclasses share one Spring context and therefore one database; tests create the data they
 * need with fresh identifiers.
 */
@SpringBootTest(
    properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
            + "com.thewings.orci.support.IntegrationTestBase$SqlCapture")
@AutoConfigureMockMvc
@Import(IntegrationTestBase.Infrastructure.class)
public abstract class IntegrationTestBase {

  /** The instant returned by the application {@link Clock} in tests. */
  public static final Instant NOW = Instant.parse("2026-11-05T09:00:00Z");

  /**
   * Test infrastructure: the database container and the fixed clock.
   *
   * <p>Imported explicitly rather than annotated as a nested {@code @TestConfiguration}, so Spring
   * does not also detect it as a default configuration class of every subclass.
   */
  public static class Infrastructure {

    /** PostgreSQL container; Spring Boot derives the datasource from it. */
    @Bean
    @ServiceConnection
    public PostgreSQLContainer postgres() {
      return new PostgreSQLContainer(DockerImageName.parse("postgres:17"));
    }

    /** Fixed clock that replaces the application clock. */
    @Bean
    @Primary
    public Clock fixedClock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  /**
   * Records the SQL that Hibernate prepares on the current thread while {@link #capture} runs.
   *
   * <p>Registered as Hibernate's statement inspector for every integration test; outside a capture
   * it passes statements through untouched.
   */
  public static final class SqlCapture implements StatementInspector {

    private static final ThreadLocal<List<String>> CAPTURED = new ThreadLocal<>();

    /** Runs {@code action} and returns the SQL statements Hibernate prepared meanwhile. */
    public static List<String> capture(Runnable action) {
      List<String> statements = new ArrayList<>();
      CAPTURED.set(statements);
      try {
        action.run();
      } finally {
        CAPTURED.remove();
      }
      return List.copyOf(statements);
    }

    @Override
    public String inspect(String sql) {
      List<String> statements = CAPTURED.get();
      if (statements != null) {
        statements.add(sql);
      }
      return sql;
    }
  }
}
