package com.thewings.orchi.score.version;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.ProcessingJob;
import com.thewings.orchi.score.ScoreVersion;
import com.thewings.orchi.score.ScoreVersionRepository;
import com.thewings.orchi.score.ScoreVersionTestHelper;
import com.thewings.orchi.score.VersionStatus;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** AT-38: concurrent publish serialization, stale base rejection, and discard permission rules. */
class PublishDiscardIT extends IntegrationTestBase {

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
   * AT-38: concurrent publish, STALE_BASE_VERSION, and AUTHOR / ABOVE_AUTHOR / withdrawn discard.
   */
  @Test
  void concurrentPublishStaleBaseAndDiscardPermissions() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account formerLeader = auth.newAccount("former");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());

    // S1: active VA + draft VD (base VA, authored by L).
    UUID s1 = scores.createScore(leader, part, "S1");
    UUID va = versions.createAndPublishFirst(leader, s1);
    UUID vd = versions.deriveDraft(leader, s1, va);

    // S2: draft VC authored by C.
    UUID s2 = scores.createScore(leader, part, "S2");
    final UUID vc = versions.createFirstDraft(conductor, s2);

    // S3: draft VL authored by L.
    UUID s3 = scores.createScore(leader, part, "S3");
    final UUID vl = versions.createFirstDraft(leader, s3);

    // S4: active V4B (superseding V4A) + stale draft VO pointing to V4A.
    UUID s4 = scores.createScore(leader, part, "S4");
    UUID v4a = versions.createAndPublishFirst(leader, s4);
    UUID v4b = versions.deriveDraft(leader, s4, v4a);
    versions.publish(leader, v4b);
    final UUID vo =
        scoreVersions
            .saveAndFlush(new ScoreVersion(s4, v4a, leader.userId(), "stale", NOW))
            .getId();

    // S5: draft VX authored by X whose membership in P is WITHDRAWN.
    final UUID formerMembership = org.addMember(leader, part, formerLeader.userId());
    mvc.perform(
            post("/api/v1/memberships/" + formerMembership + "/leave")
                .with(bearer(formerLeader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.membershipStatus").value("WITHDRAWN"));
    UUID s5 = scores.createScore(leader, part, "S5");
    final UUID vx =
        scoreVersions
            .saveAndFlush(new ScoreVersion(s5, null, formerLeader.userId(), "old draft", NOW))
            .getId();

    // 1. Two concurrent publish requests on VD (L and C behind a latch).
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<MockHttpServletResponse> f1 =
          pool.submit(() -> performPublishAfterLatch(leader, vd, ready, go));
      Future<MockHttpServletResponse> f2 =
          pool.submit(() -> performPublishAfterLatch(conductor, vd, ready, go));
      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      go.countDown();

      MockHttpServletResponse r1 = f1.get(15, TimeUnit.SECONDS);
      MockHttpServletResponse r2 = f2.get(15, TimeUnit.SECONDS);
      List<MockHttpServletResponse> responses = List.of(r1, r2);
      assertThat(responses)
          .extracting(MockHttpServletResponse::getStatus)
          .containsExactlyInAnyOrder(200, 409);

      MockHttpServletResponse conflict =
          responses.stream().filter(r -> r.getStatus() == 409).findFirst().orElseThrow();
      String conflictCode =
          objectMapper
              .readTree(conflict.getContentAsString(StandardCharsets.UTF_8))
              .get("code")
              .asString();
      assertThat(conflictCode).isEqualTo("NOT_DRAFT");
    } finally {
      pool.shutdownNow();
    }

    List<ScoreVersion> s1Versions =
        scoreVersions.findByScoreId(s1, PageRequest.of(0, 10)).getContent();
    assertThat(s1Versions.stream().filter(ScoreVersion::isActive).map(ScoreVersion::getId))
        .containsExactly(vd);
    assertThat(scoreVersions.findById(va).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.SUPERSEDED);
    List<ProcessingJob> vdJobs = jobService.list(vd, PageRequest.of(0, 10)).getContent();
    assertThat(vdJobs).hasSize(1);
    assertThat(vdJobs.get(0).getJobType()).isEqualTo(JobType.ACCOMPANIMENT);

    // 2. Publish VO with stale baseVersionId -> 409 STALE_BASE_VERSION; VO stays DRAFT, V4B stays
    // ACTIVE.
    mvc.perform(
            post("/api/v1/score-versions/" + vo + "/publish").with(bearer(leader.accessToken())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("STALE_BASE_VERSION"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/stale-base-version"));
    assertThat(scoreVersions.findById(vo).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.DRAFT);
    assertThat(scoreVersions.findById(v4b).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.ACTIVE);

    // 3. Part leader L cannot discard conductor C's draft VC -> 403; VC stays DRAFT.
    mvc.perform(
            post("/api/v1/score-versions/" + vc + "/discard").with(bearer(leader.accessToken())))
        .andExpect(status().isForbidden());
    assertThat(scoreVersions.findById(vc).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.DRAFT);

    // 4. Conductor C (ABOVE_AUTHOR) can discard L's draft VL -> 200 DISCARDED.
    mvc.perform(
            post("/api/v1/score-versions/" + vl + "/discard").with(bearer(conductor.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionId").value(vl.toString()))
        .andExpect(jsonPath("$.versionStatus").value("DISCARDED"))
        .andExpect(jsonPath("$.readiness").doesNotExist())
        .andExpect(jsonPath("$.uncertainElementCount").doesNotExist());
    assertThat(scoreVersions.findById(vl).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.DISCARDED);

    // 5. Conductor C (AUTHOR) can discard own draft VC -> 200 DISCARDED.
    mvc.perform(
            post("/api/v1/score-versions/" + vc + "/discard").with(bearer(conductor.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionId").value(vc.toString()))
        .andExpect(jsonPath("$.versionStatus").value("DISCARDED"));
    assertThat(scoreVersions.findById(vc).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.DISCARDED);

    // 6. Part leader L cannot discard VX authored by withdrawn X -> 403; VX stays DRAFT.
    mvc.perform(
            get("/api/v1/memberships/" + formerMembership).with(bearer(formerLeader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.membershipStatus").value("WITHDRAWN"));
    ScoreVersion vxBefore = scoreVersions.findById(vx).orElseThrow();
    mvc.perform(
            post("/api/v1/score-versions/" + vx + "/discard").with(bearer(leader.accessToken())))
        .andExpect(status().isForbidden());
    ScoreVersion vxAfter = scoreVersions.findById(vx).orElseThrow();
    assertThat(vxAfter.getVersionStatus()).isEqualTo(VersionStatus.DRAFT);
    assertThat(vxAfter.getStatusChangedAt()).isEqualTo(vxBefore.getStatusChangedAt());
    assertThat(vxAfter.getCreatedBy()).isEqualTo(formerLeader.userId());
  }

  private MockHttpServletResponse performPublishAfterLatch(
      Account caller, UUID versionId, CountDownLatch ready, CountDownLatch go) throws Exception {
    ready.countDown();
    go.await(5, TimeUnit.SECONDS);
    return mvc.perform(
            post("/api/v1/score-versions/" + versionId + "/publish")
                .with(bearer(caller.accessToken())))
        .andReturn()
        .getResponse();
  }
}
