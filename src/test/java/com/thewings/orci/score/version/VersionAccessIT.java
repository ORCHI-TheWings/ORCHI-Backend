package com.thewings.orci.score.version;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-39: version visibility scope and GroupLifecycleHook draft checks on assignLeader/deleteGroup.
 */
class VersionAccessIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired ScoreVersionRepository scoreVersions;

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
   * AT-39: MEMBER scope on versions/active-version, LEADER_HAS_OPEN_DRAFT, FOREIGN_DRAFT_OPEN,
   * discard on deleteGroup.
   */
  @Test
  void viewScopeAndOrgHooksCheckDrafts() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");
    Account soloLeader = auth.newAccount("solo");

    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID memberMembership = org.addMember(leader, part, member.userId());
    UUID soloGroup = org.createSubGroup(conductor, root, "Q", soloLeader.userId());

    // P's scores: S with active VA, SD with L's first draft VD.
    UUID scoreS = scores.createScore(leader, part, "S");
    UUID va = versions.createAndPublishFirst(leader, scoreS);
    UUID vd = versions.createFirstDraft(leader, scores.createScore(leader, part, "SD"));

    // Q's scores: SQ with superseded VQ0 and active VQ, SF with C's foreign first draft VF.
    UUID scoreQ = scores.createScore(soloLeader, soloGroup, "SQ");
    UUID vq0 = versions.createAndPublishFirst(soloLeader, scoreQ);
    UUID vq = versions.saveNextVersion(soloLeader, vq0);
    UUID scoreF = scores.createScore(soloLeader, soloGroup, "SF");
    UUID vf = versions.createFirstDraft(conductor, scoreF);

    // 1. M calling GET /scores/{S}/score-versions -> 403.
    mvc.perform(
            get("/api/v1/scores/" + scoreS + "/score-versions").with(bearer(member.accessToken())))
        .andExpect(status().isForbidden());

    // 2. M calling GET /scores/{S}/active-version -> 200 VA.
    mvc.perform(
            get("/api/v1/scores/" + scoreS + "/active-version").with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionId").value(va.toString()))
        .andExpect(jsonPath("$.versionStatus").value("ACTIVE"));

    // 3. M calling GET /score-versions/{VD} -> 404 (draft is outside member's view).
    mvc.perform(get("/api/v1/score-versions/" + vd).with(bearer(member.accessToken())))
        .andExpect(status().isNotFound());

    // 4. C calling assign-leader on P to M while L has open draft VD -> 409 LEADER_HAS_OPEN_DRAFT.
    mvc.perform(
            post("/api/v1/part-groups/" + part + "/assign-leader")
                .with(bearer(conductor.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"membershipId\":\"" + memberMembership + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LEADER_HAS_OPEN_DRAFT"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/leader-has-open-draft"));
    // Verify roles unchanged.
    mvc.perform(
            get("/api/v1/memberships/" + memberMembership).with(bearer(conductor.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("MEMBER"));

    // 5. K calling delete-group on Q while C has foreign draft VF -> 409 FOREIGN_DRAFT_OPEN.
    mvc.perform(
            post("/api/v1/part-groups/" + soloGroup + "/delete-group")
                .with(bearer(soloLeader.accessToken())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("FOREIGN_DRAFT_OPEN"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/foreign-draft-open"));
    // Verify Q and its versions are unchanged.
    mvc.perform(get("/api/v1/part-groups/" + soloGroup).with(bearer(soloLeader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.groupStatus").value("ACTIVE"));
    assertThat(scoreVersions.findById(vq).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.ACTIVE);
    assertThat(scoreVersions.findById(vf).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.DRAFT);

    // 6. C discards VF, then K calls delete-group on Q -> 200 DISCARDED; all versions of SQ and SF
    // DISCARDED.
    versions.discard(conductor, vf);
    mvc.perform(
            post("/api/v1/part-groups/" + soloGroup + "/delete-group")
                .with(bearer(soloLeader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.groupStatus").value("DISCARDED"));

    List<ScoreVersion> groupVersions = scoreVersions.findByScoreIdIn(List.of(scoreQ, scoreF));
    assertThat(groupVersions).hasSize(3);
    assertThat(groupVersions)
        .extracting(ScoreVersion::getVersionStatus)
        .containsOnly(VersionStatus.DISCARDED);

    // 7. K calling GET /scores/{SQ}/active-version -> 404.
    mvc.perform(
            get("/api/v1/scores/" + scoreQ + "/active-version")
                .with(bearer(soloLeader.accessToken())))
        .andExpect(status().isNotFound());
  }

  /** Manager can list score versions paged newest-first; outsider gets 404. */
  @Test
  void managerListsVersionsNewestFirstAndOutsiderGetsNotFound() throws Exception {
    Account leader = auth.newAccount("leader");
    Account outsider = auth.newAccount("outsider");
    UUID group = org.createOrchestra(leader, "G");
    org.createOrchestra(outsider, "O");
    UUID scoreId = scores.createScore(leader, group, "S");

    UUID v1 = versions.createAndPublishFirst(leader, scoreId);
    UUID v2 = versions.saveNextVersion(leader, v1);

    mvc.perform(
            get("/api/v1/scores/" + scoreId + "/score-versions")
                .param("page", "0")
                .param("size", "1")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content.length()").value(1))
        .andExpect(jsonPath("$.content[0].versionId").value(v2.toString()))
        .andExpect(jsonPath("$.page.totalElements").value(2))
        .andExpect(jsonPath("$.page.totalPages").value(2));

    mvc.perform(
            get("/api/v1/scores/" + scoreId + "/score-versions")
                .with(bearer(outsider.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/api/v1/scores/" + scoreId + "/active-version")
                .with(bearer(outsider.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/score-versions/" + v1).with(bearer(outsider.accessToken())))
        .andExpect(status().isNotFound());
  }
}
