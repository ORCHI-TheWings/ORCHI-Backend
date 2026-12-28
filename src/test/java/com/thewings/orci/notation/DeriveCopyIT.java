package com.thewings.orci.notation;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.RecognitionFixtures;
import com.thewings.orci.support.RecognitionFixtures.ElementSpec;
import com.thewings.orci.support.RecognitionFixtures.MeasureSpec;
import com.thewings.orci.support.RecognitionFixtures.Spec;
import com.thewings.orci.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-44: saving edits on an active version copies measures, elements and ScoreFile rows to the new
 * version with fresh IDs, shares fileUri, creates no RECOGNITION job, and yields readiness READY.
 */
class DeriveCopyIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired JobService jobService;
  @Autowired JsonPayloads jsonPayloads;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;
  RecognitionFixtures recognition;
  NotationTestHelper helper;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    recognition = new RecognitionFixtures(measures, elements, jobService, jsonPayloads);
    helper = new NotationTestHelper(mvc, objectMapper);
  }

  /** AT-44: the new version has 3 measures (1 excluded), 5 elements (1 CORRECTED) and 1 file. */
  @Test
  void saveCopiesMeasuresElementsAndFileRows() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID sp1 = scores.createScorePart(leader, scoreId, "1st");

    // Prepare VA: 1 ScoreFile, 3 measures (one excluded), 5 elements (one CORRECTED).
    UUID va = versions.createFirstDraft(leader, scoreId);
    final JsonNode vaFile = helper.uploadAndRegisterPng(leader, va);
    recognition.complete(
        va,
        Spec.of(
            MeasureSpec.of(
                sp1,
                "m-0-1",
                "1",
                1,
                ElementSpec.note(
                    "e-0-1-1", 0.0, 1.0, Map.of("pitch", "C#4"), RecognitionStatus.CORRECTED),
                ElementSpec.note(
                    "e-0-1-2", 1.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.RECOGNIZED)),
            MeasureSpec.excluded(
                sp1,
                "m-0-2",
                "2",
                2,
                ElementSpec.note(
                    "e-0-2-1", 0.0, 2.0, Map.of("pitch", "E4"), RecognitionStatus.RECOGNIZED),
                ElementSpec.symbol(
                    "e-0-2-2", 1.0, Map.of("kind", "fermata"), RecognitionStatus.USER_ADDED)),
            MeasureSpec.of(
                sp1,
                "m-0-3",
                "3",
                3,
                ElementSpec.note(
                    "e-0-3-1", 0.0, 1.0, Map.of("pitch", "F4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, va);

    JsonNode vaMeasures = getJsonArray(leader, "/api/v1/score-versions/" + va + "/measures");
    JsonNode vaElements = getJsonArray(leader, "/api/v1/score-versions/" + va + "/music-elements");
    JsonNode vaFiles = getJsonArray(leader, "/api/v1/score-versions/" + va + "/score-files");
    assertThat(vaMeasures).hasSize(3);
    assertThat(vaElements).hasSize(5);
    assertThat(vaFiles).hasSize(1);

    // Another manager (conductor) saves an edit that leaves measures and elements as they are.
    JsonNode saved = versions.saveEdits(conductor, va, ScoreVersionTestHelper.sharedMemoEdit());
    assertThat(saved.get("versionStatus").asString()).isEqualTo("ACTIVE");
    assertThat(saved.get("baseVersionId").asString()).isEqualTo(va.toString());
    assertThat(saved.get("readiness").asString()).isEqualTo("READY");
    assertThat(saved.get("uncertainElementCount").asInt()).isZero();
    UUID derivedId = UUID.fromString(saved.get("versionId").asString());

    JsonNode derivedMeasures =
        getJsonArray(conductor, "/api/v1/score-versions/" + derivedId + "/measures");
    JsonNode derivedElements =
        getJsonArray(conductor, "/api/v1/score-versions/" + derivedId + "/music-elements");
    JsonNode derivedFiles =
        getJsonArray(conductor, "/api/v1/score-versions/" + derivedId + "/score-files");

    assertThat(derivedMeasures).hasSize(3);
    assertThat(derivedElements).hasSize(5);
    assertThat(derivedFiles).hasSize(1);

    // Verify measure IDs are disjoint and fields match VA by stableKey.
    Set<String> vaMeasureIds = new HashSet<>();
    Map<String, JsonNode> vaMeasuresByKey = new HashMap<>();
    Map<String, String> vaMeasureIdToKey = new HashMap<>();
    for (JsonNode m : vaMeasures) {
      vaMeasureIds.add(m.get("measureId").asString());
      vaMeasuresByKey.put(m.get("stableKey").asString(), m);
      vaMeasureIdToKey.put(m.get("measureId").asString(), m.get("stableKey").asString());
    }
    Map<String, String> derivedMeasureIdToKey = new HashMap<>();
    int excludedCount = 0;
    for (JsonNode m : derivedMeasures) {
      String id = m.get("measureId").asString();
      String key = m.get("stableKey").asString();
      assertThat(id).isNotIn(vaMeasureIds);
      assertThat(m.get("versionId").asString()).isEqualTo(derivedId.toString());
      JsonNode base = vaMeasuresByKey.get(key);
      assertThat(base).isNotNull();
      assertThat(m.get("scorePartId").asString()).isEqualTo(base.get("scorePartId").asString());
      assertThat(m.get("displayNumber").asString()).isEqualTo(base.get("displayNumber").asString());
      assertThat(m.get("playOrder").asInt()).isEqualTo(base.get("playOrder").asInt());
      assertThat(m.get("isExcluded").asBoolean()).isEqualTo(base.get("isExcluded").asBoolean());
      assertThat(m.get("sourcePosition").get("bbox").get("width").asInt()).isEqualTo(520);
      assertThat(m.get("sourcePosition")).isEqualTo(base.get("sourcePosition"));
      if (m.get("isExcluded").asBoolean()) {
        excludedCount++;
      }
      derivedMeasureIdToKey.put(id, key);
    }
    assertThat(excludedCount).isEqualTo(1);

    // Verify element IDs are disjoint and fields match VA by (measureStableKey, elementStableKey).
    Set<String> vaElementIds = new HashSet<>();
    Map<String, JsonNode> vaElementsByCompositeKey = new HashMap<>();
    for (JsonNode e : vaElements) {
      vaElementIds.add(e.get("elementId").asString());
      String compositeKey =
          vaMeasureIdToKey.get(e.get("measureId").asString()) + ":" + e.get("stableKey").asString();
      vaElementsByCompositeKey.put(compositeKey, e);
    }
    int correctedCount = 0;
    for (JsonNode e : derivedElements) {
      String id = e.get("elementId").asString();
      assertThat(id).isNotIn(vaElementIds);
      String measureKey = derivedMeasureIdToKey.get(e.get("measureId").asString());
      assertThat(measureKey).isNotNull();
      String compositeKey = measureKey + ":" + e.get("stableKey").asString();
      JsonNode base = vaElementsByCompositeKey.get(compositeKey);
      assertThat(base).isNotNull();
      assertThat(e.get("stableKey").asString()).isEqualTo(base.get("stableKey").asString());
      assertThat(e.get("elementType").asString()).isEqualTo(base.get("elementType").asString());
      assertThat(e.get("beatOffset").asDouble()).isEqualTo(base.get("beatOffset").asDouble());
      assertThat(e.get("duration").asDouble()).isEqualTo(base.get("duration").asDouble());
      assertThat(e.get("valuePayload")).isEqualTo(base.get("valuePayload"));
      assertThat(e.get("sourcePosition")).isEqualTo(base.get("sourcePosition"));
      assertThat(e.get("recognitionStatus").asString())
          .isEqualTo(base.get("recognitionStatus").asString());
      if ("CORRECTED".equals(e.get("recognitionStatus").asString())) {
        correctedCount++;
      }
    }
    assertThat(correctedCount).isEqualTo(1);

    // Verify ScoreFile row has new fileId and identical fileUri.
    JsonNode derivedFile = derivedFiles.get(0);
    assertThat(derivedFile.get("fileId").asString()).isNotEqualTo(vaFile.get("fileId").asString());
    assertThat(derivedFile.get("versionId").asString()).isEqualTo(derivedId.toString());
    assertThat(derivedFile.get("fileUri").asString()).isEqualTo(vaFile.get("fileUri").asString());
    assertThat(derivedFile.get("fileType").asString()).isEqualTo(vaFile.get("fileType").asString());
    assertThat(derivedFile.get("fileOrder").asInt()).isEqualTo(vaFile.get("fileOrder").asInt());

    // No RECOGNITION job on the new version, only ACCOMPANIMENT, and readiness is READY.
    assertThat(jobService.latest(JobType.RECOGNITION, derivedId)).isEmpty();
    assertThat(jobService.list(derivedId, PageRequest.of(0, 10)).getContent())
        .extracting(ProcessingJob::getJobType)
        .containsExactly(JobType.ACCOMPANIMENT);
    mvc.perform(get("/api/v1/score-versions/" + derivedId).with(bearer(conductor.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.readiness").value("READY"))
        .andExpect(jsonPath("$.uncertainElementCount").value(0));

    // Base version VA remains completely unchanged.
    assertThat(getJsonArray(leader, "/api/v1/score-versions/" + va + "/measures"))
        .isEqualTo(vaMeasures);
    assertThat(getJsonArray(leader, "/api/v1/score-versions/" + va + "/music-elements"))
        .isEqualTo(vaElements);
  }

  private JsonNode getJsonArray(Account caller, String path) throws Exception {
    String body =
        mvc.perform(get(path).with(bearer(caller.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    return objectMapper.readTree(body);
  }
}
