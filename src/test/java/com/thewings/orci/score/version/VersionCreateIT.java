package com.thewings.orci.score.version;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.score.ScoreVersion;
import com.thewings.orci.score.ScoreVersionRepository;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.util.List;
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

/** AT-21 and AT-35: version creation makes only the first version of a score. */
class VersionCreateIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired ScoreVersionRepository scoreVersions;
  @Autowired ScoreVersionService versionService;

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

  /** AT-35: the first version is a DRAFT, and a second one is refused while it is open. */
  @Test
  void createEnforcesSingleDraft() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID s1 = scores.createScore(leader, part, "S1");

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
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/draft-already-open"))
        .andExpect(jsonPath("$.draftCreatedBy").value(leader.userId().toString()))
        .andExpect(jsonPath("$.draftCreatedAt").value(firstBody.get("createdAt").asString()));
    assertThat(scoreVersions.findByScoreId(s1, PageRequest.of(0, 10)).getTotalElements())
        .isEqualTo(1);
  }

  /**
   * AT-21 (1, 2, 6): on a score with an active version, creating a version is refused with or
   * without {@code baseVersionId}, and publishing is not an operation any more.
   */
  @Test
  void scoreWithActiveVersionChangesOnlyThroughSave() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID v1 = versions.createAndPublishFirst(leader, scoreId);

    for (String content : List.of("{}", "{\"baseVersionId\":\"" + v1 + "\"}")) {
      mvc.perform(
              post("/api/v1/scores/" + scoreId + "/score-versions")
                  .with(bearer(conductor.accessToken()))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(content))
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("VERSION_ALREADY_EXISTS"))
          .andExpect(jsonPath("$.title").value("이미 버전이 있는 악보입니다"))
          .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/version-already-exists"));
    }
    mvc.perform(
            post("/api/v1/score-versions/" + v1 + "/publish").with(bearer(conductor.accessToken())))
        .andExpect(status().isNotFound());

    assertThat(scoreVersions.findByScoreId(scoreId, PageRequest.of(0, 10)).getContent())
        .extracting(ScoreVersion::getId)
        .containsExactly(v1);
    assertThat(scoreVersions.findById(v1).orElseThrow().isActive()).isTrue();
  }

  /**
   * A derived draft left behind by the removed draft editing API blocks both creating a version and
   * saving edits on the active version until it is discarded.
   */
  @Test
  void leftoverDerivedDraftBlocksCreationAndSave() throws Exception {
    Account leader = auth.newAccount("leader");
    UUID group = org.createOrchestra(leader, "G");
    UUID scoreId = scores.createScore(leader, group, "S");
    UUID v1 = versions.createAndPublishFirst(leader, scoreId);
    UUID leftover = versionService.deriveScoreVersion(leader.userId(), v1, null);

    mvc.perform(
            post("/api/v1/scores/" + scoreId + "/score-versions")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DRAFT_ALREADY_OPEN"));
    mvc.perform(
            post("/api/v1/score-versions/" + v1 + "/save-edits")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(ScoreVersionTestHelper.sharedMemoEdit())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DRAFT_ALREADY_OPEN"))
        .andExpect(jsonPath("$.draftCreatedBy").value(leader.userId().toString()));

    versions.discard(leader, leftover);
    versions.saveNextVersion(leader, v1);
  }

  /**
   * SG7: after discarding the first draft, creating again still counts as first version, and {@code
   * changeSummary} is stored.
   */
  @Test
  void discardedFirstDraftAllowsNewFirstVersion() throws Exception {
    Account leader = auth.newAccount("leader");
    UUID group = org.createOrchestra(leader, "G");
    UUID scoreId = scores.createScore(leader, group, "S");

    UUID first = versions.createFirstDraft(leader, scoreId);
    versions.discard(leader, first);

    mvc.perform(
            post("/api/v1/scores/" + scoreId + "/score-versions")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"changeSummary\":\"다시 올림\"}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.baseVersionId").doesNotExist())
        .andExpect(jsonPath("$.versionStatus").value("DRAFT"))
        .andExpect(jsonPath("$.changeSummary").value("다시 올림"));
  }

  private JsonNode body(ResultActions result) throws Exception {
    return objectMapper.readTree(
        result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
  }
}
