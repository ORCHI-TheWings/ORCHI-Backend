package com.thewings.orchi.score.version;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.json.JsonPayloads;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.JobStatus;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.ProcessingJob;
import com.thewings.orchi.notation.Annotation;
import com.thewings.orchi.notation.MeasureRepository;
import com.thewings.orchi.notation.MusicElementRepository;
import com.thewings.orchi.notation.RecognitionStatus;
import com.thewings.orchi.notation.annotation.AnnotationRepository;
import com.thewings.orchi.score.ScoreVersion;
import com.thewings.orchi.score.ScoreVersionRepository;
import com.thewings.orchi.score.ScoreVersionTestHelper;
import com.thewings.orchi.score.VersionStatus;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.RecognitionFixtures;
import com.thewings.orchi.support.RecognitionFixtures.ElementSpec;
import com.thewings.orchi.support.RecognitionFixtures.MeasureSpec;
import com.thewings.orchi.support.RecognitionFixtures.Spec;
import com.thewings.orchi.support.ScoreFixtures;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-34 and hardening AT-08/AT-09: publishing activates a draft, rejects drafts still recognizing,
 * supersedes the prior active version, carries over private annotations and queues accompaniment.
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
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/not-draft"));

    assertThat(scoreVersions.findById(v2).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.ACTIVE);
    assertThat(scoreVersions.findById(v1).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.SUPERSEDED);
    assertThat(jobService.list(v2, PageRequest.of(0, 10)).getContent()).hasSize(1);
  }

  /**
   * Hardening AT-08: publishing a draft whose readiness is RECOGNIZING fails with 409
   * VERSION_NOT_READY and leaves versions, annotations and jobs unchanged.
   */
  @Test
  void publishRejectedWhileRecognizing() throws Exception {
    RecognizingDraftFixture fixture = setUpRecognizingDraft();

    // 1. V2 readiness is RECOGNIZING via its base-chain root V1's queued recognition job.
    mvc.perform(
            get("/api/v1/score-versions/" + fixture.v2())
                .with(bearer(fixture.leader().accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionStatus").value("DRAFT"))
        .andExpect(jsonPath("$.readiness").value("RECOGNIZING"));

    // 2. Leader tries to publish V2 -> 409 VERSION_NOT_READY.
    mvc.perform(
            post("/api/v1/score-versions/" + fixture.v2() + "/publish")
                .with(bearer(fixture.leader().accessToken())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_NOT_READY"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/version-not-ready"));

    // Versions, annotations and jobs remain unchanged.
    assertThat(scoreVersions.findById(fixture.v2()).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.DRAFT);
    assertThat(scoreVersions.findById(fixture.v1()).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.ACTIVE);

    Annotation annotationAfter = annotations.findById(fixture.annotationId()).orElseThrow();
    assertThat(annotationAfter.getVersionId()).isEqualTo(fixture.v1());
    assertThat(annotationAfter.getMeasureId()).isEqualTo(fixture.v1FirstMeasureId());
    assertThat(annotationAfter.isDetached()).isFalse();
    assertThat(annotations.findByVersionIdOrderByIdAsc(fixture.v2())).isEmpty();

    assertThat(jobService.list(fixture.v2(), PageRequest.of(0, 10)).getContent()).isEmpty();
    assertThat(jobService.get(fixture.recognitionJobId()).getStatus()).isEqualTo(JobStatus.QUEUED);
  }

  /**
   * Hardening AT-09: once the blocking recognition job ends, readiness leaves RECOGNIZING (READY),
   * publishing succeeds, and private annotations carry over to the matching stableKey measure.
   */
  @Test
  void publishAllowedAfterRecognitionCarriesAnnotations() throws Exception {
    RecognizingDraftFixture fixture = setUpRecognizingDraft();

    jobService.fail(fixture.recognitionJobId(), "result_invalid");

    // 1. V2 readiness is no longer RECOGNIZING (READY).
    mvc.perform(
            get("/api/v1/score-versions/" + fixture.v2())
                .with(bearer(fixture.leader().accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionStatus").value("DRAFT"))
        .andExpect(jsonPath("$.readiness").value("READY"));

    // 2. Leader publishes V2 -> 200 ACTIVE, V1 SUPERSEDED.
    mvc.perform(
            post("/api/v1/score-versions/" + fixture.v2() + "/publish")
                .with(bearer(fixture.leader().accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionId").value(fixture.v2().toString()))
        .andExpect(jsonPath("$.versionStatus").value("ACTIVE"))
        .andExpect(jsonPath("$.readiness").value("READY"));

    assertThat(scoreVersions.findById(fixture.v2()).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.ACTIVE);
    assertThat(scoreVersions.findById(fixture.v1()).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.SUPERSEDED);

    // Private annotation carried over to V2's measure with the same stableKey ("m1"),
    // detached=false.
    UUID v2FirstMeasureId =
        measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(fixture.v2()).stream()
            .filter(measure -> "m1".equals(measure.getStableKey()))
            .findFirst()
            .orElseThrow()
            .getId();
    assertThat(v2FirstMeasureId).isNotEqualTo(fixture.v1FirstMeasureId());

    List<Annotation> v2Annotations = annotations.findByVersionIdOrderByIdAsc(fixture.v2());
    assertThat(v2Annotations).hasSize(1);
    Annotation carried = v2Annotations.get(0);
    assertThat(carried.getId()).isNotEqualTo(fixture.annotationId());
    assertThat(carried.getVersionId()).isEqualTo(fixture.v2());
    assertThat(carried.getAuthorId()).isEqualTo(fixture.leader().userId());
    assertThat(carried.getMeasureId()).isEqualTo(v2FirstMeasureId);
    assertThat(carried.isDetached()).isFalse();

    mvc.perform(
            get("/api/v1/score-versions/" + fixture.v2() + "/annotations")
                .with(bearer(fixture.leader().accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].versionId").value(fixture.v2().toString()))
        .andExpect(jsonPath("$[0].measureId").value(v2FirstMeasureId.toString()))
        .andExpect(jsonPath("$[0].detached").value(false));

    List<ProcessingJob> v2Jobs = jobService.list(fixture.v2(), PageRequest.of(0, 10)).getContent();
    assertThat(v2Jobs).hasSize(1);
    assertThat(v2Jobs.get(0).getJobType()).isEqualTo(JobType.ACCOMPANIMENT);
    assertThat(v2Jobs.get(0).getStatus()).isEqualTo(JobStatus.QUEUED);
  }

  private RecognizingDraftFixture setUpRecognizingDraft() throws Exception {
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
    UUID v1FirstMeasureId = v1Recognized.measures().get(0).getId();
    versions.publish(leader, v1);

    UUID annotationId = createPrivateAnnotation(leader, v1, v1FirstMeasureId, "리더 개인 필기");
    UUID recognitionJobId = jobService.submit(JobType.RECOGNITION, v1, leader.userId()).getId();
    UUID v2 = versions.deriveDraft(leader, scoreId, v1);

    return new RecognizingDraftFixture(
        leader, v1, v2, v1FirstMeasureId, annotationId, recognitionJobId);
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

  private record RecognizingDraftFixture(
      Account leader,
      UUID v1,
      UUID v2,
      UUID v1FirstMeasureId,
      UUID annotationId,
      UUID recognitionJobId) {}
}
