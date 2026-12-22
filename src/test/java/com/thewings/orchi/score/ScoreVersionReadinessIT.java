package com.thewings.orchi.score;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.ProcessingJob;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * Integration tests for {@link ScoreVersionReadiness} base-chain root resolution via a single
 * recursive CTE query.
 */
class ScoreVersionReadinessIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired JobService jobService;
  @Autowired ScoreVersionRepository scoreVersions;
  @Autowired JdbcTemplate jdbc;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
  }

  @Test
  void deepDerivationChainFollowsRootRecognitionJobInConstantQueries() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());

    // Chain of 1 derived version: oneHopV1 -> oneHopV0.
    UUID oneHopScoreId = scores.createScore(leader, part, "S1-OneHop");
    UUID oneHopV0 = versions.createAndPublishFirst(leader, oneHopScoreId);
    jobService.submit(JobType.RECOGNITION, oneHopV0, leader.userId());
    UUID oneHopV1 = versions.deriveDraft(leader, oneHopScoreId, oneHopV0);
    final List<String> oneHopSql =
        SqlCapture.capture(() -> assertReadiness(leader, oneHopV1, "RECOGNIZING", 0));

    // Chain of 4 derived versions: v4 -> v3 -> v2 -> v1 -> v0.
    // Publish v0..v3 before submitting the root recognition job so publishing v1 does not cancel
    // v0's job on supersede.
    UUID fourHopScoreId = scores.createScore(leader, part, "S1-FourHop");
    UUID v0 = versions.createAndPublishFirst(leader, fourHopScoreId);
    UUID v1 = versions.deriveDraft(leader, fourHopScoreId, v0);
    versions.publish(leader, v1);
    UUID v2 = versions.deriveDraft(leader, fourHopScoreId, v1);
    versions.publish(leader, v2);
    UUID v3 = versions.deriveDraft(leader, fourHopScoreId, v2);
    versions.publish(leader, v3);
    UUID v4 = versions.deriveDraft(leader, fourHopScoreId, v3);
    final ProcessingJob recognitionJob =
        jobService.submit(JobType.RECOGNITION, v0, leader.userId());

    List<String> fourHopSql =
        SqlCapture.capture(() -> assertReadiness(leader, v4, "RECOGNIZING", 0));

    assertThat(fourHopSql).hasSameSizeAs(oneHopSql);
    assertThat(countTouchingScoreVersion(fourHopSql))
        .isEqualTo(countTouchingScoreVersion(oneHopSql));
    assertThat(fourHopSql)
        .filteredOn(sql -> sql.toLowerCase(Locale.ROOT).contains("with recursive"))
        .hasSize(1);

    // RUNNING recognition job on the root also keeps the newest draft in RECOGNIZING.
    jobService.markRunning(recognitionJob.getId(), NOW);
    assertReadiness(leader, v4, "RECOGNIZING", 0);

    // Once the root recognition job terminates without measures, readiness falls back to READ_ONLY.
    jobService.fail(recognitionJob.getId(), "test_error");
    assertReadiness(leader, v4, "READ_ONLY", 0);
  }

  @Test
  void findBaseChainRootIdHandlesRootMissingRowAndCycle() {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S-Cycle");

    UUID v0 = versions.createAndPublishFirst(leader, scoreId);
    UUID v1 = versions.deriveDraft(leader, scoreId, v0);

    assertThat(scoreVersions.findBaseChainRootId(v0)).contains(v0);
    assertThat(scoreVersions.findBaseChainRootId(v1)).contains(v0);
    assertThat(scoreVersions.findBaseChainRootId(Ids.next())).isEmpty();

    // Introduce a 2-node cycle (v1 -> v0 -> v1) directly in the DB to verify cycle termination.
    jdbc.update("UPDATE score_version SET base_version_id = ? WHERE version_id = ?", v1, v0);
    try {
      assertThat(scoreVersions.findBaseChainRootId(v1)).contains(v0);
      assertThat(scoreVersions.findBaseChainRootId(v0)).contains(v1);
    } finally {
      jdbc.update("UPDATE score_version SET base_version_id = NULL WHERE version_id = ?", v0);
    }
  }

  private void assertReadiness(
      Account caller, UUID versionId, String expectedReadiness, int expectedUncertainCount) {
    try {
      mvc.perform(get("/api/v1/score-versions/" + versionId).with(bearer(caller.accessToken())))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.versionId").value(versionId.toString()))
          .andExpect(jsonPath("$.versionStatus").value("DRAFT"))
          .andExpect(jsonPath("$.readiness").value(expectedReadiness))
          .andExpect(jsonPath("$.uncertainElementCount").value(expectedUncertainCount));
    } catch (Exception exception) {
      throw new AssertionError(exception);
    }
  }

  private static long countTouchingScoreVersion(List<String> statements) {
    return statements.stream()
        .map(sql -> sql.toLowerCase(Locale.ROOT))
        .filter(sql -> sql.contains("score_version"))
        .count();
  }
}
