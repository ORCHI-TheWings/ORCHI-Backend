package com.thewings.orci.score.version;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.score.ScoreVersion;
import com.thewings.orci.score.ScoreVersionRepository;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.score.VersionStatus;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.ScoreFixtures;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-34: publishing activates a draft, supersedes the prior active version and queues
 * accompaniment.
 */
class PublishIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired ScoreVersionRepository scoreVersions;
  @Autowired JobService jobService;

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

  /**
   * AT-34: publish activates V2, supersedes V1, queues one ACCOMPANIMENT job, and rejects
   * re-publish.
   */
  @Test
  void publishActivatesAndQueuesAccompaniment() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "1악장");

    UUID v1 = versions.createAndPublishFirst(leader, scoreId);
    UUID v2 = versions.deriveDraft(leader, scoreId, v1);

    // 1. Publish V2 -> 200 ACTIVE, publishedBy = L; V1 -> SUPERSEDED; one QUEUED ACCOMPANIMENT job.
    mvc.perform(
            post("/api/v1/score-versions/" + v2 + "/publish").with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionId").value(v2.toString()))
        .andExpect(jsonPath("$.scoreId").value(scoreId.toString()))
        .andExpect(jsonPath("$.baseVersionId").value(v1.toString()))
        .andExpect(jsonPath("$.createdBy").value(leader.userId().toString()))
        .andExpect(jsonPath("$.publishedBy").value(leader.userId().toString()))
        .andExpect(jsonPath("$.versionStatus").value("ACTIVE"))
        .andExpect(jsonPath("$.readiness").value("READ_ONLY"))
        .andExpect(jsonPath("$.uncertainElementCount").value(0));

    ScoreVersion v1After = scoreVersions.findById(v1).orElseThrow();
    assertThat(v1After.getVersionStatus()).isEqualTo(VersionStatus.SUPERSEDED);
    mvc.perform(get("/api/v1/score-versions/" + v1).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionStatus").value("SUPERSEDED"))
        .andExpect(jsonPath("$.readiness").doesNotExist())
        .andExpect(jsonPath("$.uncertainElementCount").doesNotExist());

    List<ProcessingJob> v2Jobs = jobService.list(v2, PageRequest.of(0, 10)).getContent();
    assertThat(v2Jobs).hasSize(1);
    ProcessingJob accompaniment = v2Jobs.get(0);
    assertThat(accompaniment.getJobType()).isEqualTo(JobType.ACCOMPANIMENT);
    assertThat(accompaniment.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(accompaniment.getRequestedBy()).isNull();

    // 2. Active version of S is now V2.
    mvc.perform(
            get("/api/v1/scores/" + scoreId + "/active-version").with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionId").value(v2.toString()))
        .andExpect(jsonPath("$.versionStatus").value("ACTIVE"))
        .andExpect(jsonPath("$.publishedBy").value(leader.userId().toString()));

    // 3. Re-publishing V2 fails with 409 NOT_DRAFT; state and job count remain unchanged.
    mvc.perform(
            post("/api/v1/score-versions/" + v2 + "/publish").with(bearer(leader.accessToken())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_DRAFT"))
        .andExpect(jsonPath("$.type").value("https://orci.app/problems/not-draft"));

    assertThat(scoreVersions.findById(v2).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.ACTIVE);
    assertThat(scoreVersions.findById(v1).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.SUPERSEDED);
    assertThat(jobService.list(v2, PageRequest.of(0, 10)).getContent()).hasSize(1);
  }
}
