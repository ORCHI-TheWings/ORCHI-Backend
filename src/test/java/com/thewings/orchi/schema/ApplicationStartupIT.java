package com.thewings.orchi.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thewings.orchi.support.IntegrationTestBase;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/** AT-01: the application starts on an empty PostgreSQL and Hibernate validates the schema. */
class ApplicationStartupIT extends IntegrationTestBase {

  private static final List<String> ENTITY_TABLES =
      List.of(
          "users",
          "refresh_token",
          "part_group",
          "membership",
          "announcement",
          "instrument",
          "score",
          "score_part",
          "score_version",
          "score_file",
          "measure",
          "music_element",
          "annotation",
          "accompaniment_part",
          "practice_session",
          "practice_run",
          "comprehensive_feedback",
          "practice_report",
          "processing_job");

  @Autowired JdbcTemplate jdbc;

  @Autowired EntityManagerFactory entityManagerFactory;

  @Autowired Environment environment;

  @Test
  void startsOnEmptyPostgresWithValidatedSchema() {
    // The context is up, so Hibernate's schema validation passed.
    assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
    assertThat(entityManagerFactory.getMetamodel().getEntities()).hasSize(19);

    List<Map<String, Object>> baseline =
        jdbc.queryForList("SELECT version, success FROM flyway_schema_history WHERE version = '1'");
    assertThat(baseline).hasSize(1);
    assertThat(baseline.getFirst()).containsEntry("success", true);

    List<String> tables =
        jdbc.queryForList(
            "SELECT table_name FROM information_schema.tables"
                + " WHERE table_schema = 'public' AND table_type = 'BASE TABLE'",
            String.class);
    assertThat(tables).containsAll(ENTITY_TABLES);

    Integer instruments = jdbc.queryForObject("SELECT count(*) FROM instrument", Integer.class);
    assertThat(instruments).isPositive();

    // The test runtime classpath contains the main runtimeClasspath, so H2 is absent from both.
    assertThatThrownBy(() -> Class.forName("org.h2.Driver"))
        .isInstanceOf(ClassNotFoundException.class);
  }
}
