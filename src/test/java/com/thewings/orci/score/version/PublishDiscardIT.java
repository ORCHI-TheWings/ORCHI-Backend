package com.thewings.orci.score.version;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.jobs.JobService;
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
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** AT-38: concurrent save serialization, stale base rejection, and discard permission rules. */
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

  /** AT-38: concurrent saves, STALE_BASE_VERSION, and AUTHOR / ABOVE_AUTHOR / withdrawn discard. */
  @Test
  void concurrentSavesStaleBaseAndDiscardPermissions() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account formerLeader = auth.newAccount("former");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());

    // S1: active VA.
    UUID s1 = scores.createScore(leader, part, "S1");
    final UUID va = versions.createAndPublishFirst(leader, s1);

    // S2: draft VC authored by C.
    UUID s2 = scores.createScore(leader, part, "S2");
    final UUID vc = versions.createFirstDraft(conductor, s2);

    // S3: draft VL authored by L.
    UUID s3 = scores.createScore(leader, part, "S3");
    final UUID vl = versions.createFirstDraft(leader, s3);

    // S4: active V4B (superseding V4A) + stale draft VO pointing to V4A, as the removed draft
    // editing API could leave behind.
    UUID s4 = scores.createScore(leader, part, "S4");
    UUID v4a = versions.createAndPublishFirst(leader, s4);
    final UUID v4b = versions.saveNextVersion(leader, v4a);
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

    // 1. Two concurrent saves on VA (L and C behind a latch).
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    UUID vd;
    try {
      Future<MockHttpServletResponse> f1 =
          pool.submit(() -> performSaveAfterLatch(leader, va, ready, go));
      Future<MockHttpServletResponse> f2 =
          pool.submit(() -> performSaveAfterLatch(conductor, va, ready, go));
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
      assertThat(conflictCode).isEqualTo("STALE_BASE_VERSION");

      MockHttpServletResponse saved =
          responses.stream().filter(r -> r.getStatus() == 200).findFirst().orElseThrow();
      vd =
          UUID.fromString(
              objectMapper
                  .readTree(saved.getContentAsString(StandardCharsets.UTF_8))
                  .get("versionId")
                  .asString());
    } finally {
      pool.shutdownNow();
    }

    List<ScoreVersion> s1Versions =
        scoreVersions.findByScoreId(s1, PageRequest.of(0, 10)).getContent();
    assertThat(s1Versions).hasSize(2);
    assertThat(s1Versions.stream().filter(ScoreVersion::isActive).map(ScoreVersion::getId))
        .containsExactly(vd);
    assertThat(scoreVersions.findById(va).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.SUPERSEDED);
    List<ProcessingJob> vdJobs = jobService.list(vd, PageRequest.of(0, 10)).getContent();
    assertThat(vdJobs).hasSize(1);
    assertThat(vdJobs.get(0).getJobType()).isEqualTo(JobType.ACCOMPANIMENT);

    // 2. Save VO with stale baseVersionId -> 409 STALE_BASE_VERSION; VO stays DRAFT, V4B stays
    // ACTIVE.
    mvc.perform(
            post("/api/v1/score-versions/" + vo + "/save-edits")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"baseVersionStatus\":\"DRAFT\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("STALE_BASE_VERSION"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/stale-base-version"));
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

  private MockHttpServletResponse performSaveAfterLatch(
      Account caller, UUID versionId, CountDownLatch ready, CountDownLatch go) throws Exception {
    ready.countDown();
    go.await(5, TimeUnit.SECONDS);
    return mvc.perform(
            post("/api/v1/score-versions/" + versionId + "/save-edits")
                .with(bearer(caller.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(ScoreVersionTestHelper.sharedMemoEdit())))
        .andReturn()
        .getResponse();
  }
}
