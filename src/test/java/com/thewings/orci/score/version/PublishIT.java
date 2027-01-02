package com.thewings.orci.score.version;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.notation.Annotation;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.notation.RecognitionStatus;
import com.thewings.orci.notation.annotation.AnnotationRepository;
import com.thewings.orci.score.ScoreVersion;
import com.thewings.orci.score.ScoreVersionRepository;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.score.VersionStatus;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

/**
 * AT-34 and hardening AT-08/AT-09: saving edits activates the new version, is rejected while
 * recognizing, supersedes the prior active version, carries over private annotations and queues
 * accompaniment.
 */
class PublishIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired ScoreVersionRepository scoreVersions;
  @Autowired JobService jobService;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired AnnotationRepository annotations;
  @Autowired JsonPayloads jsonPayloads;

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
   * AT-34: saving on V1 activates V2, supersedes V1, queues one ACCOMPANIMENT job, and rejects a
   * second save on V1.
   */
  @Test
  void saveActivatesAndQueuesAccompaniment() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "1악장");

    UUID v1 = versions.createAndPublishFirst(leader, scoreId);

    // 1. Save on V1 -> V2 ACTIVE, publishedBy = L; V1 -> SUPERSEDED; one QUEUED ACCOMPANIMENT job.
    JsonNode saved = versions.saveEdits(leader, v1, ScoreVersionTestHelper.sharedMemoEdit());
    final UUID v2 = UUID.fromString(saved.get("versionId").asString());
    assertThat(v2).isNotEqualTo(v1);
    assertThat(saved.get("scoreId").asString()).isEqualTo(scoreId.toString());
    assertThat(saved.get("baseVersionId").asString()).isEqualTo(v1.toString());
    assertThat(saved.get("createdBy").asString()).isEqualTo(leader.userId().toString());
    assertThat(saved.get("publishedBy").asString()).isEqualTo(leader.userId().toString());
    assertThat(saved.get("versionStatus").asString()).isEqualTo("ACTIVE");
    assertThat(saved.get("readiness").asString()).isEqualTo("READ_ONLY");
    assertThat(saved.get("uncertainElementCount").asInt()).isZero();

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

    // 3. Saving on V1 again fails with 409 STALE_BASE_VERSION; state and job count remain
    // unchanged.
    performSave(leader, v1)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("STALE_BASE_VERSION"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/stale-base-version"));

    assertThat(scoreVersions.findById(v2).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.ACTIVE);
    assertThat(scoreVersions.findById(v1).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.SUPERSEDED);
    assertThat(jobService.list(v2, PageRequest.of(0, 10)).getContent()).hasSize(1);
  }

  /**
   * Hardening AT-08: saving on a version whose readiness is RECOGNIZING fails with 409
   * VERSION_NOT_READY and leaves versions, annotations and jobs unchanged.
   */
  @Test
  void saveRejectedWhileRecognizing() throws Exception {
    RecognizingFixture fixture = setUpRecognizingVersion();
    final int v2JobsBefore =
        jobService.list(fixture.v2(), PageRequest.of(0, 10)).getContent().size();

    // 1. V2 readiness is RECOGNIZING via its base-chain root V1's queued recognition job.
    mvc.perform(
            get("/api/v1/score-versions/" + fixture.v2())
                .with(bearer(fixture.leader().accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionStatus").value("ACTIVE"))
        .andExpect(jsonPath("$.readiness").value("RECOGNIZING"));

    // 2. Leader tries to save on V2 -> 409 VERSION_NOT_READY.
    performSave(fixture.leader(), fixture.v2())
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_NOT_READY"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/version-not-ready"));

    // Versions, annotations and jobs remain unchanged.
    assertThat(scoreVersions.findByScoreIdIn(List.of(fixture.scoreId()))).hasSize(2);
    assertThat(scoreVersions.findById(fixture.v2()).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.ACTIVE);
    assertThat(scoreVersions.findById(fixture.v1()).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.SUPERSEDED);

    List<Annotation> annotationsAfter = annotations.findByVersionIdOrderByIdAsc(fixture.v2());
    assertThat(annotationsAfter).hasSize(1);
    assertThat(annotationsAfter.get(0).getId()).isEqualTo(fixture.annotationId());
    assertThat(annotationsAfter.get(0).getMeasureId()).isEqualTo(fixture.v2FirstMeasureId());
    assertThat(annotationsAfter.get(0).isDetached()).isFalse();

    assertThat(jobService.list(fixture.v2(), PageRequest.of(0, 10)).getContent())
        .hasSize(v2JobsBefore);
    assertThat(jobService.get(fixture.recognitionJobId()).getStatus()).isEqualTo(JobStatus.QUEUED);
  }

  /**
   * Hardening AT-09: once the blocking recognition job ends, readiness leaves RECOGNIZING (READY),
   * saving succeeds, and private annotations carry over to the matching stableKey measure.
   */
  @Test
  void saveAllowedAfterRecognitionCarriesAnnotations() throws Exception {
    RecognizingFixture fixture = setUpRecognizingVersion();

    jobService.fail(fixture.recognitionJobId(), "result_invalid");

    // 1. V2 readiness is no longer RECOGNIZING (READY).
    mvc.perform(
            get("/api/v1/score-versions/" + fixture.v2())
                .with(bearer(fixture.leader().accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionStatus").value("ACTIVE"))
        .andExpect(jsonPath("$.readiness").value("READY"));

    // 2. Leader saves on V2 -> V3 ACTIVE, V2 SUPERSEDED.
    JsonNode saved =
        versions.saveEdits(
            fixture.leader(), fixture.v2(), excludeMeasure(fixture.v2FirstMeasureId()));
    final UUID v3 = UUID.fromString(saved.get("versionId").asString());
    assertThat(saved.get("versionStatus").asString()).isEqualTo("ACTIVE");
    assertThat(saved.get("readiness").asString()).isEqualTo("READY");

    assertThat(scoreVersions.findById(v3).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.ACTIVE);
    assertThat(scoreVersions.findById(fixture.v2()).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.SUPERSEDED);

    // Private annotation carried over to V3's measure with the same stableKey ("m1"),
    // detached=false.
    UUID v3FirstMeasureId = firstMeasureId(v3);
    assertThat(v3FirstMeasureId).isNotEqualTo(fixture.v2FirstMeasureId());

    List<Annotation> v3Annotations = annotations.findByVersionIdOrderByIdAsc(v3);
    assertThat(v3Annotations).hasSize(1);
    Annotation carried = v3Annotations.get(0);
    assertThat(carried.getId()).isNotEqualTo(fixture.annotationId());
    assertThat(carried.getVersionId()).isEqualTo(v3);
    assertThat(carried.getAuthorId()).isEqualTo(fixture.leader().userId());
    assertThat(carried.getMeasureId()).isEqualTo(v3FirstMeasureId);
    assertThat(carried.isDetached()).isFalse();

    mvc.perform(
            get("/api/v1/score-versions/" + v3 + "/annotations")
                .with(bearer(fixture.leader().accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].versionId").value(v3.toString()))
        .andExpect(jsonPath("$[0].measureId").value(v3FirstMeasureId.toString()))
        .andExpect(jsonPath("$[0].detached").value(false));

    List<ProcessingJob> v3Jobs = jobService.list(v3, PageRequest.of(0, 10)).getContent();
    assertThat(v3Jobs).hasSize(1);
    assertThat(v3Jobs.get(0).getJobType()).isEqualTo(JobType.ACCOMPANIMENT);
    assertThat(v3Jobs.get(0).getStatus()).isEqualTo(JobStatus.QUEUED);
  }

  private ResultActions performSave(Account caller, UUID versionId) throws Exception {
    return mvc.perform(
        post("/api/v1/score-versions/" + versionId + "/save-edits")
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(ScoreVersionTestHelper.sharedMemoEdit())));
  }

  private static Map<String, Object> excludeMeasure(UUID measureId) {
    return Map.of(
        "baseVersionStatus",
        "ACTIVE",
        "measures",
        List.of(Map.of("measureId", measureId, "isExcluded", true)));
  }

  private UUID firstMeasureId(UUID versionId) {
    return measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(versionId).stream()
        .filter(measure -> "m1".equals(measure.getStableKey()))
        .findFirst()
        .orElseThrow()
        .getId();
  }

  /** Active V2 saved from V1, recognizing because V1, its base-chain root, has a queued job. */
  private RecognizingFixture setUpRecognizingVersion() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "1악장");
    UUID scorePartId = scores.createScorePart(leader, scoreId, "1st");

    UUID v1 = versions.createFirstDraft(leader, scoreId);
    RecognitionFixtures.Result v1Recognized =
        recognition.complete(
            v1,
            Spec.of(
                MeasureSpec.of(
                    scorePartId,
                    "m1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    scorePartId,
                    "m2",
                    "2",
                    2,
                    ElementSpec.note(
                        "e2", 0.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, v1);

    UUID v1SecondMeasureId = v1Recognized.measures().get(1).getId();
    UUID v2 =
        UUID.fromString(
            versions
                .saveEdits(leader, v1, excludeMeasure(v1SecondMeasureId))
                .get("versionId")
                .asString());
    UUID v2FirstMeasureId = firstMeasureId(v2);
    UUID annotationId = createPrivateAnnotation(leader, v2, v2FirstMeasureId, "리더 개인 필기");
    UUID recognitionJobId = jobService.submit(JobType.RECOGNITION, v1, leader.userId()).getId();

    return new RecognizingFixture(
        leader, scoreId, v1, v2, v2FirstMeasureId, annotationId, recognitionJobId);
  }

  private UUID createPrivateAnnotation(Account caller, UUID versionId, UUID measureId, String text)
      throws Exception {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("measureId", measureId.toString());
    body.put("annotationType", "MEMO");
    body.put("sourcePosition", Map.of("page", 0, "x", 10, "y", 20));
    body.put("contentPayload", Map.of("text", text));
    body.put("visibility", "PRIVATE");

    String response =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/annotations")
                    .with(bearer(caller.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(body)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode json = objectMapper.readTree(response);
    return UUID.fromString(json.get("annotationId").asString());
  }

  private record RecognizingFixture(
      Account leader,
      UUID scoreId,
      UUID v1,
      UUID v2,
      UUID v2FirstMeasureId,
      UUID annotationId,
      UUID recognitionJobId) {}
}
