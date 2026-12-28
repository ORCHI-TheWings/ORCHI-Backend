package com.thewings.orci.notation;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.RecognitionFixtures;
import com.thewings.orci.support.RecognitionFixtures.ElementSpec;
import com.thewings.orci.support.RecognitionFixtures.MeasureSpec;
import com.thewings.orci.support.RecognitionFixtures.Result;
import com.thewings.orci.support.RecognitionFixtures.Spec;
import com.thewings.orci.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-41: reads measures and elements of a recognized score version. */
class MeasureElementReadIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired JobService jobService;
  @Autowired JsonPayloads jsonPayloads;
  @Autowired JdbcTemplate jdbc;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;
  RecognitionFixtures recognition;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    recognition = new RecognitionFixtures(measures, elements, jobService, jsonPayloads);
  }

  /**
   * AT-41: version shows READY/0 uncertain, measures filter by scorePartId in ascending playOrder,
   * elements list all or filtered by scorePartId, and single-item getters return 200.
   */
  @Test
  void readsRecognizedMeasuresAndElements() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID sp1 = scores.createScorePart(leader, scoreId, "1st Violin");
    UUID sp2 = scores.createScorePart(leader, scoreId, "2nd Violin");
    UUID versionId = versions.createFirstDraft(leader, scoreId);

    // Insert playOrder 2 before playOrder 1 on SP1 to prove ordering is by playOrder ascending.
    Result seeded =
        recognition.complete(
            versionId,
            Spec.of(
                MeasureSpec.of(
                    sp1,
                    "m-0-2",
                    "2",
                    2,
                    ElementSpec.note(
                        "e-0-2-1", 0.0, 1.0, Map.of("pitch", "E4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    sp1,
                    "m-0-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-0-1-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED),
                    ElementSpec.symbol(
                        "e-0-1-2", 0.5, Map.of("kind", "staccato"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    sp2,
                    "m-1-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-1-1-1",
                        0.0,
                        2.0,
                        Map.of("pitch", "G3"),
                        RecognitionStatus.RECOGNIZED))));

    Measure sp1Measure2 = seeded.measures().get(0);
    Measure sp1Measure1 = seeded.measures().get(1);
    final MusicElement sampleElement = seeded.elements().get(1);

    // 1. GET /api/v1/score-versions/{V} -> readiness: READY, uncertainElementCount: 0.
    mvc.perform(get("/api/v1/score-versions/" + versionId).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.readiness").value("READY"))
        .andExpect(jsonPath("$.uncertainElementCount").value(0));

    // 2. GET /api/v1/score-versions/{V}/measures?scorePartId={SP1} -> 2 items, playOrder asc,
    // isExcluded: false.
    String sp1MeasuresBody =
        mvc.perform(
                get("/api/v1/score-versions/" + versionId + "/measures")
                    .param("scorePartId", sp1.toString())
                    .with(bearer(leader.accessToken())))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].measureId").value(sp1Measure1.getId().toString()))
            .andExpect(jsonPath("$[0].versionId").value(versionId.toString()))
            .andExpect(jsonPath("$[0].scorePartId").value(sp1.toString()))
            .andExpect(jsonPath("$[0].stableKey").value("m-0-1"))
            .andExpect(jsonPath("$[0].displayNumber").value("1"))
            .andExpect(jsonPath("$[0].playOrder").value(1))
            .andExpect(jsonPath("$[0].isExcluded").value(false))
            .andExpect(jsonPath("$[1].measureId").value(sp1Measure2.getId().toString()))
            .andExpect(jsonPath("$[1].playOrder").value(2))
            .andExpect(jsonPath("$[1].isExcluded").value(false))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode sp1MeasuresJson = objectMapper.readTree(sp1MeasuresBody);
    assertThat(sp1MeasuresJson.get(0).get("playOrder").asInt())
        .isLessThan(sp1MeasuresJson.get(1).get("playOrder").asInt());

    // 3. GET /api/v1/score-versions/{V}/music-elements -> 4 items.
    mvc.perform(
            get("/api/v1/score-versions/" + versionId + "/music-elements")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(4));

    // 4. GET /api/v1/score-versions/{V}/music-elements?scorePartId={SP1} -> 3 items.
    String sp1ElementsBody =
        mvc.perform(
                get("/api/v1/score-versions/" + versionId + "/music-elements")
                    .param("scorePartId", sp1.toString())
                    .with(bearer(leader.accessToken())))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(3))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode sp1ElementsJson = objectMapper.readTree(sp1ElementsBody);
    List<String> sp1MeasureIds =
        List.of(sp1Measure1.getId().toString(), sp1Measure2.getId().toString());
    for (JsonNode item : sp1ElementsJson) {
      assertThat(item.get("measureId").asString()).isIn(sp1MeasureIds);
    }

    // 5. GET /api/v1/measures/{id} and GET /api/v1/music-elements/{id} -> both 200.
    mvc.perform(get("/api/v1/measures/" + sp1Measure1.getId()).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.measureId").value(sp1Measure1.getId().toString()))
        .andExpect(jsonPath("$.versionId").value(versionId.toString()))
        .andExpect(jsonPath("$.scorePartId").value(sp1.toString()))
        .andExpect(jsonPath("$.stableKey").value("m-0-1"))
        .andExpect(jsonPath("$.displayNumber").value("1"))
        .andExpect(jsonPath("$.playOrder").value(1))
        .andExpect(jsonPath("$.isExcluded").value(false))
        .andExpect(jsonPath("$.sourcePosition.fileOrder").value(0))
        .andExpect(jsonPath("$.sourcePosition.page").value(0))
        .andExpect(jsonPath("$.sourcePosition.bbox.x").value(210))
        .andExpect(jsonPath("$.sourcePosition.bbox.y").value(480))
        .andExpect(jsonPath("$.sourcePosition.bbox.width").value(520))
        .andExpect(jsonPath("$.sourcePosition.bbox.height").value(180));

    // A measure whose area is unknown keeps its file and page; one recognized before positions
    // were stored has no position at all. Both are read without an error.
    jdbc.update(
        "UPDATE measure SET source_position = '{\"fileOrder\": 0, \"page\": 0, \"bbox\": null}'"
            + " WHERE measure_id = ?",
        sp1Measure1.getId());
    jdbc.update(
        "UPDATE measure SET source_position = NULL WHERE measure_id = ?", sp1Measure2.getId());
    mvc.perform(
            get("/api/v1/score-versions/" + versionId + "/measures")
                .param("scorePartId", sp1.toString())
                .with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].sourcePosition.fileOrder").value(0))
        .andExpect(jsonPath("$[0].sourcePosition.page").value(0))
        .andExpect(jsonPath("$[0].sourcePosition.bbox").value(nullValue()))
        .andExpect(jsonPath("$[1].sourcePosition").value(nullValue()));
    mvc.perform(get("/api/v1/measures/" + sp1Measure2.getId()).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sourcePosition").value(nullValue()));

    mvc.perform(
            get("/api/v1/music-elements/" + sampleElement.getId())
                .with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.elementId").value(sampleElement.getId().toString()))
        .andExpect(jsonPath("$.measureId").value(sp1Measure1.getId().toString()))
        .andExpect(jsonPath("$.stableKey").value("e-0-1-1"))
        .andExpect(jsonPath("$.elementType").value("NOTE"))
        .andExpect(jsonPath("$.beatOffset").value(0.0))
        .andExpect(jsonPath("$.duration").value(1.0))
        .andExpect(jsonPath("$.valuePayload.pitch").value("C4"))
        .andExpect(jsonPath("$.sourcePosition.page").value(0))
        .andExpect(jsonPath("$.recognitionStatus").value("RECOGNIZED"));
  }

  /** Visibility: non-viewer gets 404 on draft and outsider gets 404 on active. */
  @Test
  void visibilityFollowsVersionViewerRules() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");
    final Account outsider = auth.newAccount("outsider");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, part, member.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID sp1 = scores.createScorePart(leader, scoreId, "1st");
    UUID versionId = versions.createFirstDraft(leader, scoreId);

    Result seeded =
        recognition.complete(
            versionId,
            Spec.of(
                MeasureSpec.of(
                    sp1,
                    "m-0-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-0-1-1",
                        0.0,
                        1.0,
                        Map.of("pitch", "C4"),
                        RecognitionStatus.RECOGNIZED))));
    UUID measureId = seeded.measures().get(0).getId();
    UUID elementId = seeded.elements().get(0).getId();

    // Draft is invisible to regular MEMBER (404, not 403).
    mvc.perform(
            get("/api/v1/score-versions/" + versionId + "/measures")
                .with(bearer(member.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/api/v1/score-versions/" + versionId + "/music-elements")
                .with(bearer(member.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/measures/" + measureId).with(bearer(member.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/music-elements/" + elementId).with(bearer(member.accessToken())))
        .andExpect(status().isNotFound());

    // Once published, MEMBER can read all 4 endpoints, while outsider still gets 404.
    versions.publish(leader, versionId);

    mvc.perform(
            get("/api/v1/score-versions/" + versionId + "/measures")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1));
    mvc.perform(
            get("/api/v1/score-versions/" + versionId + "/music-elements")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1));
    mvc.perform(get("/api/v1/measures/" + measureId).with(bearer(member.accessToken())))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/music-elements/" + elementId).with(bearer(member.accessToken())))
        .andExpect(status().isOk());

    mvc.perform(get("/api/v1/measures/" + measureId).with(bearer(outsider.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/music-elements/" + elementId).with(bearer(outsider.accessToken())))
        .andExpect(status().isNotFound());
  }
}
