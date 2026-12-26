package com.thewings.orci.schema;

import static org.assertj.core.api.Assertions.assertThat;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.support.IntegrationTestBase;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Migration {@code V17_1} on a database that already has parts: the names take the form the API
 * stores, and the parts of a score get different ones.
 */
class UniquePartNameMigrationIT extends IntegrationTestBase {

  /** A schema of its own, so that the older version leaves the shared tables alone. */
  private static final String SCHEMA = "unique_part_name_migration";

  @Autowired Flyway flyway;

  @Autowired JdbcTemplate jdbc;

  @AfterEach
  void dropSchema() {
    jdbc.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
  }

  @Test
  void existingNamesBecomeUniqueInAScore() {
    migrateTo("16.1");
    UUID group = Ids.next();
    jdbc.update(
        "INSERT INTO "
            + SCHEMA
            + ".part_group (group_id, root_group_id, name, group_status, status_changed_at)"
            + " VALUES (?, ?, 'P', 'ACTIVE', now())",
        group,
        group);
    String longest = "가".repeat(100);
    UUID duplicates =
        insertScoreWithParts(
            group, "플루트 1st", "플루트 1st", "플루트 1st ", "플루트 1st (2)", "\t튜바", "튜바\u3000", "\u3000");
    UUID longNames =
        insertScoreWithParts(
            group, "플루트 1st", "  " + longest, longest + "나", " ".repeat(100) + "오보에");

    migrateTo("17.1");

    assertThat(partNames(duplicates))
        .containsExactly(
            "플루트 1st", "플루트 1st (3)", "플루트 1st (4)", "플루트 1st (2)", "튜바", "튜바 (2)", "파트");
    assertThat(partNames(longNames))
        .containsExactly("플루트 1st", longest, "가".repeat(96) + " (2)", "오보에");
  }

  private void migrateTo(String version) {
    Flyway.configure()
        .configuration(flyway.getConfiguration())
        .schemas(SCHEMA)
        .target(version)
        .load()
        .migrate();
  }

  /** Adds a score with parts of these names, the first one the oldest. */
  private UUID insertScoreWithParts(UUID group, String... partNames) {
    UUID score = Ids.next();
    jdbc.update(
        "INSERT INTO "
            + SCHEMA
            + ".score (score_id, group_id, title, source_type) VALUES (?, ?, 'S', 'UPLOADED')",
        score,
        group);
    for (String partName : partNames) {
      jdbc.update(
          "INSERT INTO "
              + SCHEMA
              + ".score_part (score_part_id, score_id, part_name) VALUES (?, ?, ?)",
          Ids.next(),
          score,
          partName);
    }
    return score;
  }

  private List<String> partNames(UUID score) {
    return jdbc.queryForList(
        "SELECT part_name FROM " + SCHEMA + ".score_part WHERE score_id = ? ORDER BY score_part_id",
        String.class,
        score);
  }
}
