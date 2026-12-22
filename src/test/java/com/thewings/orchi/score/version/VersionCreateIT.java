package com.thewings.orchi.score.version;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.score.ScoreVersionRepository;
import com.thewings.orchi.score.ScoreVersionTestHelper;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-35: version creation enforces the single-draft invariant and base-version rules. */
class VersionCreateIT extends IntegrationTestBase {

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

  /** AT-35: single open draft, baseVersionId rules on S1 and S2, and PATCH changeSummary. */
  @Test
  void createEnforcesSingleDraftAndBaseRules() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID s1 = scores.createScore(leader, part, "S1");
    UUID s2 = scores.createScore(leader, part, "S2");

    // S2 has superseded VS and active VA.
    UUID vs = versions.createAndPublishFirst(leader, s2);
    UUID vaDraft = versions.deriveDraft(leader, s2, vs);
    versions.publish(leader, vaDraft);
    final UUID va = vaDraft;

    // 1. First version on S1 with {} -> 201 DRAFT, READ_ONLY, uncertainElementCount = 0.
    ResultActions createdFirst =
        mvc.perform(
                post("/api/v1/scores/" + s1 + "/score-versions")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.scoreId").value(s1.toString()))
            .andExpect(jsonPath("$.baseVersionId").doesNotExist())
            .andExpect(jsonPath("$.createdBy").value(leader.userId().toString()))
            .andExpect(jsonPath("$.publishedBy").doesNotExist())
            .andExpect(jsonPath("$.versionStatus").value("DRAFT"))
            .andExpect(jsonPath("$.createdAt").value(NOW.toString()))
            .andExpect(jsonPath("$.readiness").value("READ_ONLY"))
            .andExpect(jsonPath("$.uncertainElementCount").value(0));
    JsonNode firstBody = body(createdFirst);
    UUID firstId = UUID.fromString(firstBody.get("versionId").asString());
    createdFirst.andExpect(header().string("Location", "/api/v1/score-versions/" + firstId));

    // 2. Creating a second draft on S1 -> 409 DRAFT_ALREADY_OPEN with draftCreatedBy &
    // draftCreatedAt.
    mvc.perform(
            post("/api/v1/scores/" + s1 + "/score-versions")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DRAFT_ALREADY_OPEN"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/draft-already-open"))
        .andExpect(jsonPath("$.draftCreatedBy").value(leader.userId().toString()))
        .andExpect(jsonPath("$.draftCreatedAt").value(firstBody.get("createdAt").asString()));
    assertThat(scoreVersions.findByScoreId(s1, PageRequest.of(0, 10)).getTotalElements())
        .isEqualTo(1);

    // 3. Creating on S2 without baseVersionId -> 409 BASE_VERSION_REQUIRED.
    mvc.perform(
            post("/api/v1/scores/" + s2 + "/score-versions")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("BASE_VERSION_REQUIRED"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/base-version-required"));
    assertThat(scoreVersions.findByScoreId(s2, PageRequest.of(0, 10)).getTotalElements())
        .isEqualTo(2);

    // 4. Creating on S2 with superseded VS as base -> 409 INVALID_BASE_VERSION.
    mvc.perform(
            post("/api/v1/scores/" + s2 + "/score-versions")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"baseVersionId\":\"" + vs + "\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("INVALID_BASE_VERSION"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/invalid-base-version"));
    assertThat(scoreVersions.findByScoreId(s2, PageRequest.of(0, 10)).getTotalElements())
        .isEqualTo(2);

    // 5. Creating on S2 with active VA as base -> 201 DRAFT with baseVersionId = VA.
    ResultActions derived =
        mvc.perform(
                post("/api/v1/scores/" + s2 + "/score-versions")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"baseVersionId\":\"" + va + "\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.scoreId").value(s2.toString()))
            .andExpect(jsonPath("$.baseVersionId").value(va.toString()))
            .andExpect(jsonPath("$.createdBy").value(leader.userId().toString()))
            .andExpect(jsonPath("$.versionStatus").value("DRAFT"))
            .andExpect(jsonPath("$.readiness").value("READ_ONLY"))
            .andExpect(jsonPath("$.uncertainElementCount").value(0));
    UUID derivedId = UUID.fromString(body(derived).get("versionId").asString());
    derived.andExpect(header().string("Location", "/api/v1/score-versions/" + derivedId));

    // 6. PATCH changeSummary -> 200 and reflected on subsequent GET.
    mvc.perform(
            patch("/api/v1/score-versions/" + derivedId)
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"changeSummary\":\"보잉 수정\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionId").value(derivedId.toString()))
        .andExpect(jsonPath("$.baseVersionId").value(va.toString()))
        .andExpect(jsonPath("$.versionStatus").value("DRAFT"))
        .andExpect(jsonPath("$.changeSummary").value("보잉 수정"));

    mvc.perform(get("/api/v1/score-versions/" + derivedId).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.changeSummary").value("보잉 수정"));
  }

  /**
   * SG7: after discarding the first draft, creating again with {} still counts as first version.
   */
  @Test
  void discardedFirstDraftAllowsNewFirstVersionWithoutBase() throws Exception {
    Account leader = auth.newAccount("leader");
    UUID group = org.createOrchestra(leader, "G");
    UUID scoreId = scores.createScore(leader, group, "S");

    UUID first = versions.createFirstDraft(leader, scoreId);
    versions.discard(leader, first);

    mvc.perform(
            post("/api/v1/scores/" + scoreId + "/score-versions")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.baseVersionId").doesNotExist())
        .andExpect(jsonPath("$.versionStatus").value("DRAFT"));
  }

  /** Non-author manager gets 403 on PATCH; author gets 409 NOT_DRAFT on an active version. */
  @Test
  void patchRequiresAuthorAndDraftStatus() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID draftId = versions.createFirstDraft(leader, scoreId);

    mvc.perform(
            patch("/api/v1/score-versions/" + draftId)
                .with(bearer(conductor.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"changeSummary\":\"x\"}"))
        .andExpect(status().isForbidden());

    versions.publish(leader, draftId);
    mvc.perform(
            patch("/api/v1/score-versions/" + draftId)
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"changeSummary\":\"x\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_DRAFT"));
  }

  private JsonNode body(ResultActions result) throws Exception {
    return objectMapper.readTree(
        result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
  }
}
