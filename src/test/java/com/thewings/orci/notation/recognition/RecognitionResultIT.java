package com.thewings.orci.notation.recognition;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.id.UuidV7;
import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.common.storage.ObjectStore;
import com.thewings.orci.infra.s3.StorageProperties;
import com.thewings.orci.jobs.EventResult;
import com.thewings.orci.jobs.JobError;
import com.thewings.orci.jobs.JobEvent;
import com.thewings.orci.jobs.JobEventType;
import com.thewings.orci.jobs.JobOutcome;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.JobView;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.jobs.ResultInvalidException;
import com.thewings.orci.notation.ElementType;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElement;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.notation.RecognitionStatus;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.NotationJsonFixtures;
import com.thewings.orci.support.NotationJsonFixtures.Artifact;
import com.thewings.orci.support.NotationJsonFixtures.ElementInput;
import com.thewings.orci.support.NotationJsonFixtures.MeasureInput;
import com.thewings.orci.support.NotationJsonFixtures.PartInput;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.ScoreFixtures;
import com.thewings.orci.support.StorageFixtures;
import com.zaxxer.hikari.HikariDataSource;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * AT-75, AT-76, AT-77: recognition result validation, loading of measures and elements, failure
 * rollback with zero writes, and post-commit cleanup of failed attempt prefixes.
 */
@TestPropertySource(properties = "orci.ai.notation-max-bytes=1MB")
class RecognitionResultIT extends IntegrationTestBase {

  private static final String WORKER_VERSION = "orci-ai-worker/0.2.0 recognition/0.1.0";

  private static final byte[] PNG_SIGNATURE =
      new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired JobService jobService;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired JsonPayloads jsonPayloads;
  @Autowired ObjectStore objectStore;
  @Autowired S3Client s3Client;
  @Autowired StorageProperties storageProperties;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;
  @Autowired PlatformTransactionManager txManager;
  @Autowired RecognitionResultHandler recognitionResultHandler;

  private AuthFixtures auth;
  private OrgFixtures org;
  private ScoreFixtures scores;
  private ScoreVersionTestHelper versions;
  private StorageFixtures storage;
  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    storage = new StorageFixtures(s3Client, storageProperties);
  }

  /**
   * AT-75: a valid section 5.5 {@code notation.json} loads 6 measures (3 per part) and 10 elements
   * (1 {@code UNCERTAIN}) with backend UUIDv7 IDs, {@code isExcluded = false}, {@code
   * source_position} of measures and elements as received with page 0 added ({@code {"fileOrder":
   * 0, "page": 0, "bbox": null}}) and {@code NEEDS_REVIEW} readiness.
   */
  @Test
  void validResultLoadsMeasuresAndElements() throws Exception {
    Account leader = auth.newAccount("at75-leader");
    DraftFixture draft = createTwoPartDraftWithFile(leader, "AT-75");

    ProcessingJob job = jobService.latest(JobType.RECOGNITION, draft.versionId()).orElseThrow();
    assertThat(job.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(job.getAttempt()).isZero();

    String prefix = NotationJsonFixtures.attemptPrefix(draft.versionId(), job.getId(), 1);
    Artifact notation =
        NotationJsonFixtures.twoPartStandard(
            job.getId(), draft.versionId(), draft.fileId(), draft.part1Id(), draft.part2Id());
    NotationJsonFixtures.putAttemptOutputs(storage, prefix, notation);

    Instant startedAt = NOW.plusSeconds(2);
    // 1. STARTED(1)
    assertThat(
            jobService.onEvent(
                startedEvent(job.getId(), draft.versionId(), 1, startedAt, startedAt)))
        .isEqualTo(EventResult.APPLIED);

    // 2. SUCCEEDED(1)
    Map<String, Object> result = notation.toEventResult(storageProperties.bucket(), prefix);
    assertThat(
            jobService.onEvent(
                succeededEvent(
                    job.getId(),
                    draft.versionId(),
                    1,
                    startedAt,
                    startedAt.plusSeconds(30),
                    result)))
        .isEqualTo(EventResult.APPLIED);

    JobView completed = JobView.of(jobService.get(job.getId()));
    assertThat(completed.status()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(completed.attempt()).isEqualTo(1);
    assertThat(completed.resultRef()).isEqualTo(prefix);
    assertThat(completed.workerVersion()).isEqualTo(WORKER_VERSION);
    assertThat(completed.finishedAt()).isEqualTo(NOW);
    assertThat(completed.errorCode()).isNull();

    // Verify 6 Measure rows (3 for P1, 3 for P2), UUIDv7 IDs, stableKey & order, isExcluded=false.
    List<Measure> p1Measures =
        measures.findByVersionIdAndScorePartIdOrderByPlayOrderAscIdAsc(
            draft.versionId(), draft.part1Id());
    List<Measure> p2Measures =
        measures.findByVersionIdAndScorePartIdOrderByPlayOrderAscIdAsc(
            draft.versionId(), draft.part2Id());
    assertThat(p1Measures).hasSize(3);
    assertThat(p2Measures).hasSize(3);
    assertThat(p1Measures)
        .extracting(Measure::getStableKey)
        .containsExactly("m-0-1", "m-0-2", "m-0-3");
    assertThat(p1Measures).extracting(Measure::getDisplayNumber).containsExactly("1", "2", "3");
    assertThat(p1Measures).extracting(Measure::getPlayOrder).containsExactly(1, 2, 3);
    assertThat(p2Measures)
        .extracting(Measure::getStableKey)
        .containsExactly("m-1-1", "m-1-2", "m-1-3");
    assertThat(p2Measures).extracting(Measure::getDisplayNumber).containsExactly("1", "2", "3");
    assertThat(p2Measures).extracting(Measure::getPlayOrder).containsExactly(1, 2, 3);

    List<Measure> allMeasures =
        measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(draft.versionId());
    assertThat(allMeasures).hasSize(6);
    for (Measure measure : allMeasures) {
      assertThat(UuidV7.isV7(measure.getId())).isTrue();
      assertThat(measure.isExcluded()).isFalse();
      Map<String, Object> measurePosition = jsonPayloads.read(measure.getSourcePosition());
      assertThat(measurePosition).containsOnlyKeys("fileOrder", "page", "bbox");
      assertThat(measurePosition.get("fileOrder")).isEqualTo(0);
      assertThat(measurePosition.get("page")).isEqualTo(0);
      assertThat(measurePosition.get("bbox")).isNull();
    }

    // Verify 10 MusicElement rows, 1 UNCERTAIN, UUIDv7 IDs, exact source_position.
    List<MusicElement> allElements = elements.findByVersionId(draft.versionId());
    assertThat(allElements).hasSize(10);
    assertThat(
            allElements.stream()
                .filter(e -> e.getRecognitionStatus() == RecognitionStatus.UNCERTAIN)
                .count())
        .isEqualTo(1L);
    assertThat(
            allElements.stream()
                .filter(e -> e.getRecognitionStatus() == RecognitionStatus.RECOGNIZED)
                .count())
        .isEqualTo(9L);
    for (MusicElement element : allElements) {
      assertThat(UuidV7.isV7(element.getId())).isTrue();
      Map<String, Object> sourcePosition = jsonPayloads.read(element.getSourcePosition());
      assertThat(sourcePosition).containsOnlyKeys("fileOrder", "page", "bbox");
      assertThat(sourcePosition.get("fileOrder")).isEqualTo(0);
      assertThat(sourcePosition.get("page")).isEqualTo(0);
      assertThat(sourcePosition.get("bbox")).isNull();
    }

    // 3. GET /api/v1/score-versions/{V} -> readiness: NEEDS_REVIEW, uncertainElementCount: 1.
    mvc.perform(
            get("/api/v1/score-versions/" + draft.versionId()).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.readiness").value("NEEDS_REVIEW"))
        .andExpect(jsonPath("$.uncertainElementCount").value(1));

    // GET /api/v1/score-versions/{V}/measures -> 6 measures in playOrder / part order.
    String measuresBody =
        mvc.perform(
                get("/api/v1/score-versions/" + draft.versionId() + "/measures")
                    .with(bearer(leader.accessToken())))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(6))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode measuresJson = objectMapper.readTree(measuresBody);
    List<String> expectedOrder = List.of("m-0-1", "m-1-1", "m-0-2", "m-1-2", "m-0-3", "m-1-3");
    for (int i = 0; i < expectedOrder.size(); i++) {
      JsonNode item = measuresJson.get(i);
      assertThat(item.get("stableKey").asString()).isEqualTo(expectedOrder.get(i));
      assertThat(item.get("isExcluded").asBoolean()).isFalse();
      assertThat(UuidV7.isV7(UUID.fromString(item.get("measureId").asString()))).isTrue();
    }
  }

  /**
   * AT-76: all 9 invalid recognition result cases fail permanently with {@code FAILED
   * result_invalid}, write zero measures/elements, add no outbox row, and leave readiness {@code
   * READ_ONLY}.
   */
  @Test
  void invalidResultFailsWithoutWrites() throws Exception {
    Account leader = auth.newAccount("at76-leader");
    String bucket = storageProperties.bucket();

    // Case 1: event sha256 differs from file.
    DraftFixture v1 = createRunningTwoPartDraft(leader, "AT-76-1");
    Artifact base1 = twoPartStandard(v1);
    String prefix1 = NotationJsonFixtures.attemptPrefix(v1.versionId(), v1.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, prefix1, base1);
    Map<String, Object> result1 = base1.toEventResult(bucket, prefix1);
    @SuppressWarnings("unchecked")
    Map<String, Object> notationRef1 = (Map<String, Object>) result1.get("notation");
    notationRef1.put("sha256", "0".repeat(64));
    assertInvalidResultFailsCleanly(leader, v1, result1);

    // Case 2: event byteSize differs from file.
    DraftFixture v2 = createRunningTwoPartDraft(leader, "AT-76-2");
    Artifact base2 = twoPartStandard(v2);
    String prefix2 = NotationJsonFixtures.attemptPrefix(v2.versionId(), v2.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, prefix2, base2);
    Map<String, Object> result2 = base2.toEventResult(bucket, prefix2);
    @SuppressWarnings("unchecked")
    Map<String, Object> notationRef2 = (Map<String, Object>) result2.get("notation");
    notationRef2.put("byteSize", base2.byteSize() + 1L);
    assertInvalidResultFailsCleanly(leader, v2, result2);

    // Case 3: summary.elementCount differs from actual.
    DraftFixture v3 = createRunningTwoPartDraft(leader, "AT-76-3");
    Artifact base3 = twoPartStandard(v3);
    String prefix3 = NotationJsonFixtures.attemptPrefix(v3.versionId(), v3.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, prefix3, base3);
    Map<String, Object> result3 = base3.toEventResult(bucket, prefix3);
    @SuppressWarnings("unchecked")
    Map<String, Object> summary3 = (Map<String, Object>) result3.get("summary");
    summary3.put("elementCount", base3.summary().elementCount() + 1);
    assertInvalidResultFailsCleanly(leader, v3, result3);

    // Case 4: duplicate element stableKey across different parts/measures within the version.
    DraftFixture v4 = createRunningTwoPartDraft(leader, "AT-76-4");
    Artifact base4 = twoPartStandard(v4);
    ObjectNode node4 = NotationJsonFixtures.parseObject(base4.bytes());
    ObjectNode secondPartFirstElement =
        (ObjectNode) node4.get("parts").get(1).get("measures").get(0).get("elements").get(0);
    secondPartFirstElement.put("stableKey", "e-0-1-1");
    Artifact mutated4 = NotationJsonFixtures.fromNode(node4, base4.summary());
    String prefix4 = NotationJsonFixtures.attemptPrefix(v4.versionId(), v4.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, prefix4, mutated4);
    assertInvalidResultFailsCleanly(leader, v4, mutated4.toEventResult(bucket, prefix4));

    // Case 5: measure stableKey starts with "usr-".
    DraftFixture v5 = createRunningTwoPartDraft(leader, "AT-76-5");
    Artifact base5 = twoPartStandard(v5);
    ObjectNode node5 = NotationJsonFixtures.parseObject(base5.bytes());
    ObjectNode firstMeasure5 = (ObjectNode) node5.get("parts").get(0).get("measures").get(0);
    firstMeasure5.put("stableKey", "usr-019403a1-11aa-7d55-8c22-6a0b7e9f4c10");
    Artifact mutated5 = NotationJsonFixtures.fromNode(node5, base5.summary());
    String prefix5 = NotationJsonFixtures.attemptPrefix(v5.versionId(), v5.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, prefix5, mutated5);
    assertInvalidResultFailsCleanly(leader, v5, mutated5.toEventResult(bucket, prefix5));

    // Case 6: file's jobId differs from the job.
    DraftFixture v6 = createRunningTwoPartDraft(leader, "AT-76-6");
    Artifact base6 = twoPartStandard(v6);
    ObjectNode node6 = NotationJsonFixtures.parseObject(base6.bytes());
    node6.put("jobId", Ids.next().toString());
    Artifact mutated6 = NotationJsonFixtures.fromNode(node6, base6.summary());
    String prefix6 = NotationJsonFixtures.attemptPrefix(v6.versionId(), v6.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, prefix6, mutated6);
    assertInvalidResultFailsCleanly(leader, v6, mutated6.toEventResult(bucket, prefix6));

    // Case 7: parts[] has 3 parts while score has 2 ScoreParts (SG13 / D16).
    DraftFixture v7 = createRunningTwoPartDraft(leader, "AT-76-7");
    Artifact threeParts =
        NotationJsonFixtures.build(
            v7.jobId(),
            v7.versionId(),
            v7.fileId(),
            List.of(v7.part1Id(), v7.part2Id(), Ids.next()));
    String prefix7 = NotationJsonFixtures.attemptPrefix(v7.versionId(), v7.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, prefix7, threeParts);
    assertInvalidResultFailsCleanly(leader, v7, threeParts.toEventResult(bucket, prefix7));

    // Case 8: notation.json object does not exist in storage.
    DraftFixture v8 = createRunningTwoPartDraft(leader, "AT-76-8");
    Artifact base8 = twoPartStandard(v8);
    String prefix8 = NotationJsonFixtures.attemptPrefix(v8.versionId(), v8.jobId(), 1);
    // Upload only companion files, intentionally omitting notation.json.
    storage.put(
        prefix8 + "score.musicxml", NotationJsonFixtures.SAMPLE_MUSIC_XML, "application/xml");
    storage.put(
        prefix8 + "metadata.json", NotationJsonFixtures.SAMPLE_METADATA_JSON, "application/json");
    assertInvalidResultFailsCleanly(leader, v8, base8.toEventResult(bucket, prefix8));

    // Case 9: notation.json exceeds orci.ai.notation-max-bytes (1MB, SG18).
    DraftFixture v9 = createRunningTwoPartDraft(leader, "AT-76-9");
    Artifact base9 = twoPartStandard(v9);
    ObjectNode node9 = NotationJsonFixtures.parseObject(base9.bytes());
    // Pad an ignored top-level field so the JSON is structurally valid yet > 1 MiB.
    node9.put("padding", "x".repeat(1_100_000));
    Artifact oversized9 = NotationJsonFixtures.fromNode(node9, base9.summary());
    assertThat(oversized9.byteSize()).isGreaterThan(1024L * 1024L);
    String prefix9 = NotationJsonFixtures.attemptPrefix(v9.versionId(), v9.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, prefix9, oversized9);
    assertInvalidResultFailsCleanly(leader, v9, oversized9.toEventResult(bucket, prefix9));
  }

  /**
   * AT-77: succeeding on attempt 2 deletes attempt 1's prefix while keeping attempt 2's 3 objects,
   * and terminal failure at attempt 3 deletes all 3 attempt prefixes.
   */
  @Test
  void finishedJobDeletesFailedAttemptPrefixes() throws Exception {
    Account leader = auth.newAccount("at77-leader");
    final String bucket = storageProperties.bucket();

    // 1. Job J: QUEUED at attempt 1 (attempt 1 ended in retryable failure).
    DraftFixture v1 = createTwoPartDraftWithFile(leader, "AT-77-J");
    UUID jobJ = v1.jobId();
    Instant t = NOW.plusSeconds(1);
    assertThat(jobService.onEvent(startedEvent(jobJ, v1.versionId(), 1, t, t)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(
            jobService.onEvent(
                failedEvent(jobJ, v1.versionId(), 1, t, t.plusSeconds(5), "pipeline_error", true)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(jobService.get(jobJ).getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(jobService.get(jobJ).getAttempt()).isEqualTo(1);

    String jobJAttempt1 = NotationJsonFixtures.attemptPrefix(v1.versionId(), jobJ, 1);
    String jobJAttempt2 = NotationJsonFixtures.attemptPrefix(v1.versionId(), jobJ, 2);
    storage.put(
        jobJAttempt1 + "score.musicxml", NotationJsonFixtures.SAMPLE_MUSIC_XML, "application/xml");
    storage.put(
        jobJAttempt1 + "metadata.json",
        NotationJsonFixtures.SAMPLE_METADATA_JSON,
        "application/json");
    Artifact jobJNotation = twoPartStandard(v1);
    NotationJsonFixtures.putAttemptOutputs(storage, jobJAttempt2, jobJNotation);

    assertThat(objectStore.listKeys(jobJAttempt1)).hasSize(2);
    assertThat(objectStore.listKeys(jobJAttempt2)).hasSize(3);

    // STARTED(2), SUCCEEDED(2)
    Instant t2 = t.plusSeconds(40);
    assertThat(jobService.onEvent(startedEvent(jobJ, v1.versionId(), 2, t2, t2)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(
            jobService.onEvent(
                succeededEvent(
                    jobJ,
                    v1.versionId(),
                    2,
                    t2,
                    t2.plusSeconds(20),
                    jobJNotation.toEventResult(bucket, jobJAttempt2))))
        .isEqualTo(EventResult.APPLIED);

    JobView jobJFinal = JobView.of(jobService.get(jobJ));
    assertThat(jobJFinal.status()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(jobJFinal.resultRef()).isEqualTo(jobJAttempt2);
    assertThat(jobJFinal.attempt()).isEqualTo(2);
    assertThat(measures.countByVersionId(v1.versionId())).isEqualTo(6L);
    assertThat(elements.findByVersionId(v1.versionId())).hasSize(10);

    // Attempt 1 prefix is deleted; attempt 2's 3 objects remain.
    assertThat(objectStore.listKeys(jobJAttempt1)).isEmpty();
    assertThat(objectStore.listKeys(jobJAttempt2))
        .containsExactlyInAnyOrder(
            jobJAttempt2 + "score.musicxml",
            jobJAttempt2 + "metadata.json",
            jobJAttempt2 + "notation.json");

    // 2. Job K: RUNNING at attempt 3 with 1 object in each of /1/, /2/, /3/.
    DraftFixture v2 = createTwoPartDraftWithFile(leader, "AT-77-K");
    UUID jobK = v2.jobId();
    assertThat(jobService.onEvent(startedEvent(jobK, v2.versionId(), 1, t, t)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(
            jobService.onEvent(
                failedEvent(jobK, v2.versionId(), 1, t, t.plusSeconds(5), "pipeline_error", true)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(
            jobService.onEvent(
                startedEvent(jobK, v2.versionId(), 2, t.plusSeconds(40), t.plusSeconds(40))))
        .isEqualTo(EventResult.APPLIED);
    assertThat(
            jobService.onEvent(
                failedEvent(
                    jobK,
                    v2.versionId(),
                    2,
                    t.plusSeconds(40),
                    t.plusSeconds(45),
                    "pipeline_error",
                    true)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(
            jobService.onEvent(
                startedEvent(jobK, v2.versionId(), 3, t.plusSeconds(170), t.plusSeconds(170))))
        .isEqualTo(EventResult.APPLIED);
    assertThat(jobService.get(jobK).getStatus()).isEqualTo(JobStatus.RUNNING);
    assertThat(jobService.get(jobK).getAttempt()).isEqualTo(3);

    for (int attempt = 1; attempt <= 3; attempt++) {
      String attemptPrefix = NotationJsonFixtures.attemptPrefix(v2.versionId(), jobK, attempt);
      storage.put(
          attemptPrefix + "artifact.bin",
          ("attempt-" + attempt).getBytes(StandardCharsets.UTF_8),
          "application/octet-stream");
    }
    String jobRootPrefix = "recognition/" + v2.versionId() + "/" + jobK + "/";
    assertThat(objectStore.listKeys(jobRootPrefix)).hasSize(3);

    // FAILED(3, pipeline_error, retryable: true) -> terminal FAILED because attempt == maxAttempts.
    assertThat(
            jobService.onEvent(
                failedEvent(
                    jobK,
                    v2.versionId(),
                    3,
                    t.plusSeconds(170),
                    t.plusSeconds(180),
                    "pipeline_error",
                    true)))
        .isEqualTo(EventResult.APPLIED);

    JobView jobKFinal = JobView.of(jobService.get(jobK));
    assertThat(jobKFinal.status()).isEqualTo(JobStatus.FAILED);
    assertThat(jobKFinal.errorCode()).isEqualTo("pipeline_error");
    assertThat(jobKFinal.finishedAt()).isEqualTo(NOW);
    assertThat(objectStore.listKeys(jobRootPrefix)).isEmpty();
  }

  /**
   * F10: malformed pages, sourcePosition/bbox coordinates, unsorted or >6-decimal beatOffset, and
   * mismatched result.notation.bucket all end in FAILED result_invalid with zero DB writes.
   */
  @Test
  void malformedPagesCoordinatesBeatOffsetAndBucketFailWithoutWrites() throws Exception {
    Account leader = auth.newAccount("f10-leader");
    String bucket = storageProperties.bucket();

    // 1. Empty pages[]
    DraftFixture d1 = createRunningTwoPartDraft(leader, "F10-pages");
    Artifact a1 = twoPartStandard(d1);
    ObjectNode n1 = NotationJsonFixtures.parseObject(a1.bytes());
    n1.putArray("pages");
    Artifact m1 = NotationJsonFixtures.fromNode(n1, a1.summary());
    String p1 = NotationJsonFixtures.attemptPrefix(d1.versionId(), d1.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p1, m1);
    assertInvalidResultFailsCleanly(leader, d1, m1.toEventResult(bucket, p1));

    // 2. sourcePosition with unknown fileOrder / invalid bbox
    DraftFixture d2 = createRunningTwoPartDraft(leader, "F10-sourcepos");
    Artifact a2 = twoPartStandard(d2);
    ObjectNode n2 = NotationJsonFixtures.parseObject(a2.bytes());
    ObjectNode badBbox =
        ((ObjectNode)
                n2.get("parts")
                    .get(0)
                    .get("measures")
                    .get(0)
                    .get("elements")
                    .get(0)
                    .get("sourcePosition"))
            .putObject("bbox");
    badBbox.put("x", 10);
    badBbox.put("y", -5);
    badBbox.put("width", 20);
    badBbox.put("height", 40);
    Artifact m2 = NotationJsonFixtures.fromNode(n2, a2.summary());
    String p2 = NotationJsonFixtures.attemptPrefix(d2.versionId(), d2.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p2, m2);
    assertInvalidResultFailsCleanly(leader, d2, m2.toEventResult(bucket, p2));

    // 3a. Unsorted beatOffset within measure
    DraftFixture d3 = createRunningTwoPartDraft(leader, "F10-unsorted");
    Artifact a3 = twoPartStandard(d3);
    ObjectNode n3 = NotationJsonFixtures.parseObject(a3.bytes());
    ((ObjectNode) n3.get("parts").get(0).get("measures").get(1).get("elements").get(0))
        .put("beatOffset", 2.0);
    ((ObjectNode) n3.get("parts").get(0).get("measures").get(1).get("elements").get(1))
        .put("beatOffset", 1.0);
    Artifact m3 = NotationJsonFixtures.fromNode(n3, a3.summary());
    String p3 = NotationJsonFixtures.attemptPrefix(d3.versionId(), d3.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p3, m3);
    assertInvalidResultFailsCleanly(leader, d3, m3.toEventResult(bucket, p3));

    // 3b. beatOffset exceeding 6 decimal places
    DraftFixture d4 = createRunningTwoPartDraft(leader, "F10-scale");
    Artifact a4 = twoPartStandard(d4);
    ObjectNode n4 = NotationJsonFixtures.parseObject(a4.bytes());
    ((ObjectNode) n4.get("parts").get(0).get("measures").get(0).get("elements").get(0))
        .put("beatOffset", new BigDecimal("0.1234567"));
    Artifact m4 = NotationJsonFixtures.fromNode(n4, a4.summary());
    String p4 = NotationJsonFixtures.attemptPrefix(d4.versionId(), d4.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p4, m4);
    assertInvalidResultFailsCleanly(leader, d4, m4.toEventResult(bucket, p4));

    // 4. Mismatched result.notation.bucket
    DraftFixture d5 = createRunningTwoPartDraft(leader, "F10-bucket");
    Artifact a5 = twoPartStandard(d5);
    String p5 = NotationJsonFixtures.attemptPrefix(d5.versionId(), d5.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p5, a5);
    assertInvalidResultFailsCleanly(leader, d5, a5.toEventResult("wrong-bucket", p5));

    // 5. Missing pages[].fileId (required UUID per spec §5.5)
    DraftFixture d6 = createRunningTwoPartDraft(leader, "F13-missing-fileid");
    Artifact a6 = twoPartStandard(d6);
    ObjectNode n6 = NotationJsonFixtures.parseObject(a6.bytes());
    ((ObjectNode) n6.get("pages").get(0)).remove("fileId");
    Artifact m6 = NotationJsonFixtures.fromNode(n6, a6.summary());
    String p6 = NotationJsonFixtures.attemptPrefix(d6.versionId(), d6.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p6, m6);
    assertInvalidResultFailsCleanly(leader, d6, m6.toEventResult(bucket, p6));
  }

  /**
   * F11: NUL (\u0000) in stableKey, displayNumber, nested valuePayload or sourcePosition, and
   * unpaired surrogates or overlong stableKey fail up front as FAILED result_invalid instead of
   * escaping as a PostgreSQL rollback error. Valid supplementary Unicode (e.g. G-clef) persists.
   */
  @Test
  void nulAndPostgresUnsafeStringsFailAsResultInvalidWithoutRollback() throws Exception {
    Account leader = auth.newAccount("f11-leader");
    String bucket = storageProperties.bucket();

    // 1. NUL in measure stableKey
    DraftFixture d1 = createRunningTwoPartDraft(leader, "F11-nul-mkey");
    Artifact a1 = twoPartStandard(d1);
    ObjectNode n1 = NotationJsonFixtures.parseObject(a1.bytes());
    ((ObjectNode) n1.get("parts").get(0).get("measures").get(0)).put("stableKey", "m-0-1\u0000");
    Artifact m1 = NotationJsonFixtures.fromNode(n1, a1.summary());
    String p1 = NotationJsonFixtures.attemptPrefix(d1.versionId(), d1.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p1, m1);
    assertInvalidResultFailsCleanly(leader, d1, m1.toEventResult(bucket, p1));

    // 2. NUL in element stableKey
    DraftFixture d2 = createRunningTwoPartDraft(leader, "F11-nul-ekey");
    Artifact a2 = twoPartStandard(d2);
    ObjectNode n2 = NotationJsonFixtures.parseObject(a2.bytes());
    ((ObjectNode) n2.get("parts").get(0).get("measures").get(0).get("elements").get(0))
        .put("stableKey", "e-0-1-1\u0000");
    Artifact m2 = NotationJsonFixtures.fromNode(n2, a2.summary());
    String p2 = NotationJsonFixtures.attemptPrefix(d2.versionId(), d2.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p2, m2);
    assertInvalidResultFailsCleanly(leader, d2, m2.toEventResult(bucket, p2));

    // 3. NUL in displayNumber
    DraftFixture d3 = createRunningTwoPartDraft(leader, "F11-nul-disp");
    Artifact a3 = twoPartStandard(d3);
    ObjectNode n3 = NotationJsonFixtures.parseObject(a3.bytes());
    ((ObjectNode) n3.get("parts").get(0).get("measures").get(0)).put("displayNumber", "1\u0000");
    Artifact m3 = NotationJsonFixtures.fromNode(n3, a3.summary());
    String p3 = NotationJsonFixtures.attemptPrefix(d3.versionId(), d3.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p3, m3);
    assertInvalidResultFailsCleanly(leader, d3, m3.toEventResult(bucket, p3));

    // 4. NUL nested inside valuePayload (both object key and nested value)
    DraftFixture d4 = createRunningTwoPartDraft(leader, "F11-nul-payload-val");
    Artifact a4 = twoPartStandard(d4);
    ObjectNode n4 = NotationJsonFixtures.parseObject(a4.bytes());
    ((ObjectNode)
            n4.get("parts")
                .get(0)
                .get("measures")
                .get(0)
                .get("elements")
                .get(1)
                .get("valuePayload")
                .get("pitch"))
        .put("step", "G\u0000");
    Artifact m4 = NotationJsonFixtures.fromNode(n4, a4.summary());
    String p4 = NotationJsonFixtures.attemptPrefix(d4.versionId(), d4.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p4, m4);
    assertInvalidResultFailsCleanly(leader, d4, m4.toEventResult(bucket, p4));

    DraftFixture d5 = createRunningTwoPartDraft(leader, "F11-nul-payload-key");
    Artifact a5 = twoPartStandard(d5);
    ObjectNode n5 = NotationJsonFixtures.parseObject(a5.bytes());
    ((ObjectNode)
            n5.get("parts")
                .get(0)
                .get("measures")
                .get(0)
                .get("elements")
                .get(0)
                .get("valuePayload"))
        .put("bad\u0000key", "x");
    Artifact m5 = NotationJsonFixtures.fromNode(n5, a5.summary());
    String p5 = NotationJsonFixtures.attemptPrefix(d5.versionId(), d5.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p5, m5);
    assertInvalidResultFailsCleanly(leader, d5, m5.toEventResult(bucket, p5));

    // 5. NUL in sourcePosition and overlong stableKey
    DraftFixture d6 = createRunningTwoPartDraft(leader, "F11-nul-sourcepos");
    Artifact a6 = twoPartStandard(d6);
    ObjectNode n6 = NotationJsonFixtures.parseObject(a6.bytes());
    ((ObjectNode)
            n6.get("parts")
                .get(0)
                .get("measures")
                .get(0)
                .get("elements")
                .get(0)
                .get("sourcePosition"))
        .put("meta", "a\u0000b");
    Artifact m6 = NotationJsonFixtures.fromNode(n6, a6.summary());
    String p6 = NotationJsonFixtures.attemptPrefix(d6.versionId(), d6.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p6, m6);
    assertInvalidResultFailsCleanly(leader, d6, m6.toEventResult(bucket, p6));

    DraftFixture d7 = createRunningTwoPartDraft(leader, "F11-long-key");
    Artifact a7 = twoPartStandard(d7);
    ObjectNode n7 = NotationJsonFixtures.parseObject(a7.bytes());
    ((ObjectNode) n7.get("parts").get(0).get("measures").get(0))
        .put("stableKey", "m-" + "k".repeat(260));
    Artifact m7 = NotationJsonFixtures.fromNode(n7, a7.summary());
    String p7 = NotationJsonFixtures.attemptPrefix(d7.versionId(), d7.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p7, m7);
    assertInvalidResultFailsCleanly(leader, d7, m7.toEventResult(bucket, p7));

    // 6. Positive control: valid surrogate pair (musical G-clef U+1D11E) persists cleanly.
    DraftFixture ok = createRunningTwoPartDraft(leader, "F11-valid-unicode");
    Artifact baseOk = twoPartStandard(ok);
    ObjectNode nodeOk = NotationJsonFixtures.parseObject(baseOk.bytes());
    ((ObjectNode)
            nodeOk
                .get("parts")
                .get(0)
                .get("measures")
                .get(0)
                .get("elements")
                .get(0)
                .get("valuePayload"))
        .put("glyph", Character.toString(0x1D11E));
    Artifact validUnicode = NotationJsonFixtures.fromNode(nodeOk, baseOk.summary());
    String okPrefix = NotationJsonFixtures.attemptPrefix(ok.versionId(), ok.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, okPrefix, validUnicode);

    Instant startedAt = NOW.plusSeconds(1);
    assertThat(
            jobService.onEvent(
                succeededEvent(
                    ok.jobId(),
                    ok.versionId(),
                    1,
                    startedAt,
                    startedAt.plusSeconds(10),
                    validUnicode.toEventResult(bucket, okPrefix))))
        .isEqualTo(EventResult.APPLIED);
    assertThat(jobService.get(ok.jobId()).getStatus()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(measures.countByVersionId(ok.versionId())).isEqualTo(6L);
  }

  /**
   * F12: PostgreSQL jsonb numeric overflow ({@code 1e-20000}) in {@code valuePayload} or {@code
   * sourcePosition}, duplicate JSON object keys, and {@code null} {@code resultRef} all fail
   * cleanly as {@code FAILED result_invalid} with zero DB writes and without aborting the outer
   * transaction.
   */
  @Test
  void jsonbNumericOverflowDuplicateKeyAndNullResultRefFailAsResultInvalid() throws Exception {
    Account leader = auth.newAccount("f12-leader");
    String bucket = storageProperties.bucket();

    // 1. 1e-20000 in valuePayload (double -> 0.0, but PostgreSQL jsonb rejects numeric overflow)
    DraftFixture d1 = createRunningTwoPartDraft(leader, "F12-numeric-payload");
    Artifact a1 = twoPartStandard(d1);
    String raw1 = new String(a1.bytes(), StandardCharsets.UTF_8);
    String overflowPayloadJson = raw1.replace("\"beats\":4", "\"beats\":4,\"tiny\":1e-20000");
    assertThat(overflowPayloadJson).isNotEqualTo(raw1);
    Artifact m1 =
        NotationJsonFixtures.fromBytes(
            overflowPayloadJson.getBytes(StandardCharsets.UTF_8), a1.summary());
    String p1 = NotationJsonFixtures.attemptPrefix(d1.versionId(), d1.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p1, m1);
    assertInvalidResultFailsCleanly(leader, d1, m1.toEventResult(bucket, p1));

    // 2. 1e-20000 in sourcePosition
    DraftFixture d2 = createRunningTwoPartDraft(leader, "F12-numeric-sourcepos");
    Artifact a2 = twoPartStandard(d2);
    String raw2 = new String(a2.bytes(), StandardCharsets.UTF_8);
    String overflowSourcePosJson =
        raw2.replaceFirst("\"bbox\":null", "\"bbox\":null,\"tiny\":1e-20000");
    assertThat(overflowSourcePosJson).isNotEqualTo(raw2);
    Artifact m2 =
        NotationJsonFixtures.fromBytes(
            overflowSourcePosJson.getBytes(StandardCharsets.UTF_8), a2.summary());
    String p2 = NotationJsonFixtures.attemptPrefix(d2.versionId(), d2.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p2, m2);
    assertInvalidResultFailsCleanly(leader, d2, m2.toEventResult(bucket, p2));

    // 3. Duplicate object keys in notation.json
    DraftFixture d3 = createRunningTwoPartDraft(leader, "F12-dup-keys");
    Artifact a3 = twoPartStandard(d3);
    String raw3 = new String(a3.bytes(), StandardCharsets.UTF_8);
    String dupKeysJson = raw3.replace("\"beats\":4", "\"beats\":4,\"beats\":3");
    assertThat(dupKeysJson).isNotEqualTo(raw3);
    Artifact m3 =
        NotationJsonFixtures.fromBytes(dupKeysJson.getBytes(StandardCharsets.UTF_8), a3.summary());
    String p3 = NotationJsonFixtures.attemptPrefix(d3.versionId(), d3.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p3, m3);
    assertInvalidResultFailsCleanly(leader, d3, m3.toEventResult(bucket, p3));

    // 4. Null resultRef on JobOutcome -> FAILED result_invalid, zero DB writes
    DraftFixture d4 = createRunningTwoPartDraft(leader, "F12-null-resultref");
    Artifact a4 = twoPartStandard(d4);
    String p4 = NotationJsonFixtures.attemptPrefix(d4.versionId(), d4.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p4, a4);
    final List<Map<String, Object>> outboxBefore = outboxRows(d4.jobId());

    jobService.succeed(
        d4.jobId(), new JobOutcome(null, WORKER_VERSION, a4.toEventResult(bucket, p4)));

    JobView d4After = JobView.of(jobService.get(d4.jobId()));
    assertThat(d4After.status()).isEqualTo(JobStatus.FAILED);
    assertThat(d4After.errorCode()).isEqualTo(JobService.RESULT_INVALID_ERROR_CODE);
    assertThat(d4After.finishedAt()).isEqualTo(NOW);
    assertThat(d4After.resultRef()).isNull();
    assertThat(measures.countByVersionId(d4.versionId())).isZero();
    assertThat(elements.findByVersionId(d4.versionId())).isEmpty();
    assertThat(outboxRows(d4.jobId())).isEqualTo(outboxBefore);
    mvc.perform(get("/api/v1/score-versions/" + d4.versionId()).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.readiness").value("READ_ONLY"))
        .andExpect(jsonPath("$.uncertainElementCount").value(0));
  }

  /**
   * F14: jsonb pre-verification runs under a JDBC savepoint on the outer transaction's single
   * Hikari connection (never acquiring a second pooled connection), and rolling back the savepoint
   * on a PostgreSQL jsonb rejection leaves the outer transaction healthy and committable.
   */
  @Test
  void jsonbVerificationUsesSingleConnectionWithinOuterTransaction() throws Exception {
    assertThat(dataSource).isInstanceOf(HikariDataSource.class);
    HikariDataSource hikari = (HikariDataSource) dataSource;
    Account leader = auth.newAccount("f14-leader");
    String bucket = storageProperties.bucket();
    TransactionTemplate tx = new TransactionTemplate(txManager);

    // 1. Invalid 1e-20000 payload inside an outer transaction: active Hikari connections stay 1
    // and the outer transaction remains healthy after savepoint rollback.
    DraftFixture bad = createRunningTwoPartDraft(leader, "F14-bad");
    Artifact baseBad = twoPartStandard(bad);
    String rawBad = new String(baseBad.bytes(), StandardCharsets.UTF_8);
    String overflowJson = rawBad.replace("\"beats\":4", "\"beats\":4,\"tiny\":1e-20000");
    Artifact mutatedBad =
        NotationJsonFixtures.fromBytes(
            overflowJson.getBytes(StandardCharsets.UTF_8), baseBad.summary());
    String badPrefix = NotationJsonFixtures.attemptPrefix(bad.versionId(), bad.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, badPrefix, mutatedBad);
    JobView badJobView = JobView.of(jobService.get(bad.jobId()));
    Map<String, Object> badResult = mutatedBad.toEventResult(bucket, badPrefix);

    tx.executeWithoutResult(
        status -> {
          // Force the outer transaction to hold its single pooled connection.
          assertThat(measures.countByVersionId(bad.versionId())).isZero();
          assertThat(hikari.getHikariPoolMXBean().getActiveConnections()).isEqualTo(1);

          assertThatThrownBy(
                  () ->
                      recognitionResultHandler.apply(
                          badJobView, new JobOutcome(badPrefix, WORKER_VERSION, badResult)))
              .isInstanceOf(ResultInvalidException.class);

          // Active connections never exceeded 1, and the outer tx is still usable after savepoint
          // rollback.
          assertThat(hikari.getHikariPoolMXBean().getActiveConnections()).isEqualTo(1);
          assertThat(measures.countByVersionId(bad.versionId())).isZero();
          assertThat(status.isRollbackOnly()).isFalse();
        });

    // 2. Valid payload inside an outer transaction: active Hikari connections stay 1 and rows
    // persist cleanly.
    DraftFixture good = createRunningTwoPartDraft(leader, "F14-good");
    Artifact goodNotation = twoPartStandard(good);
    String goodPrefix = NotationJsonFixtures.attemptPrefix(good.versionId(), good.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, goodPrefix, goodNotation);
    JobView goodJobView = JobView.of(jobService.get(good.jobId()));
    Map<String, Object> goodResult = goodNotation.toEventResult(bucket, goodPrefix);

    tx.executeWithoutResult(
        status -> {
          assertThat(measures.countByVersionId(good.versionId())).isZero();
          assertThat(hikari.getHikariPoolMXBean().getActiveConnections()).isEqualTo(1);

          recognitionResultHandler.apply(
              goodJobView, new JobOutcome(goodPrefix, WORKER_VERSION, goodResult));

          assertThat(hikari.getHikariPoolMXBean().getActiveConnections()).isEqualTo(1);
          assertThat(measures.countByVersionId(good.versionId())).isEqualTo(6L);
        });

    assertThat(measures.countByVersionId(good.versionId())).isEqualTo(6L);
    assertThat(elements.findByVersionId(good.versionId())).hasSize(10);
  }

  /**
   * Hardening AT-11: measures and elements are mapped by {@code parts[].scorePartId} rather than by
   * {@code ScorePart} ID order.
   */
  @Test
  void mapsPartsByScorePartId() throws Exception {
    Account leader = auth.newAccount("hardening-at11-leader");
    DraftFixture draft = createRunningTwoPartDraft(leader, "Hardening-AT-11");
    String bucket = storageProperties.bucket();

    Map<String, Object> sourcePos = Map.of("fileOrder", 0);
    Map<String, Object> notePayload =
        Map.of(
            "pitch",
            Map.of("step", "C", "alter", 0, "octave", 4),
            "noteType",
            "quarter",
            "dots",
            0,
            "voice",
            1,
            "staff",
            1);

    // parts[0]: partIndex 0, scorePartId = P2, 3 measures.
    List<MeasureInput> p2MeasureInputs =
        List.of(
            new MeasureInput(
                "m-0-1",
                "1",
                1,
                List.of(
                    new ElementInput(
                        "e-0-1-1",
                        ElementType.NOTE,
                        0.0,
                        1.0,
                        notePayload,
                        sourcePos,
                        RecognitionStatus.RECOGNIZED))),
            new MeasureInput(
                "m-0-2",
                "2",
                2,
                List.of(
                    new ElementInput(
                        "e-0-2-1",
                        ElementType.NOTE,
                        0.0,
                        1.0,
                        notePayload,
                        sourcePos,
                        RecognitionStatus.RECOGNIZED))),
            new MeasureInput(
                "m-0-3",
                "3",
                3,
                List.of(
                    new ElementInput(
                        "e-0-3-1",
                        ElementType.NOTE,
                        0.0,
                        1.0,
                        notePayload,
                        sourcePos,
                        RecognitionStatus.RECOGNIZED))));

    // parts[1]: partIndex 1, scorePartId = P1, 1 measure.
    List<MeasureInput> p1MeasureInputs =
        List.of(
            new MeasureInput(
                "m-1-1",
                "1",
                1,
                List.of(
                    new ElementInput(
                        "e-1-1-1",
                        ElementType.NOTE,
                        0.0,
                        1.0,
                        notePayload,
                        sourcePos,
                        RecognitionStatus.RECOGNIZED))));

    Artifact notation =
        NotationJsonFixtures.fromParts(
            draft.jobId(),
            draft.versionId(),
            draft.fileId(),
            List.of(
                new PartInput(0, draft.part2Id(), "Part 2", p2MeasureInputs),
                new PartInput(1, draft.part1Id(), "Part 1", p1MeasureInputs)));
    String prefix = NotationJsonFixtures.attemptPrefix(draft.versionId(), draft.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, prefix, notation);

    Instant startedAt = NOW.plusSeconds(1);
    assertThat(
            jobService.onEvent(
                succeededEvent(
                    draft.jobId(),
                    draft.versionId(),
                    1,
                    startedAt,
                    startedAt.plusSeconds(15),
                    notation.toEventResult(bucket, prefix))))
        .isEqualTo(EventResult.APPLIED);

    JobView completed = JobView.of(jobService.get(draft.jobId()));
    assertThat(completed.status()).isEqualTo(JobStatus.SUCCEEDED);
    assertThat(completed.errorCode()).isNull();
    assertThat(completed.resultRef()).isEqualTo(prefix);

    List<Measure> p2Measures =
        measures.findByVersionIdAndScorePartIdOrderByPlayOrderAscIdAsc(
            draft.versionId(), draft.part2Id());
    List<Measure> p1Measures =
        measures.findByVersionIdAndScorePartIdOrderByPlayOrderAscIdAsc(
            draft.versionId(), draft.part1Id());

    assertThat(p2Measures).hasSize(3);
    assertThat(p2Measures)
        .extracting(Measure::getStableKey)
        .containsExactly("m-0-1", "m-0-2", "m-0-3");
    assertThat(p2Measures)
        .allSatisfy(m -> assertThat(m.getScorePartId()).isEqualTo(draft.part2Id()));

    assertThat(p1Measures).hasSize(1);
    assertThat(p1Measures).extracting(Measure::getStableKey).containsExactly("m-1-1");
    assertThat(p1Measures)
        .allSatisfy(m -> assertThat(m.getScorePartId()).isEqualTo(draft.part1Id()));

    List<MusicElement> allElements = elements.findByVersionId(draft.versionId());
    assertThat(allElements).hasSize(4);
  }

  /**
   * Hardening AT-12: foreign, duplicate, or missing {@code parts[].scorePartId} fails permanently
   * with {@code FAILED result_invalid} and writes zero measures or elements.
   */
  @Test
  void rejectsInvalidScorePartIds() throws Exception {
    Account leader = auth.newAccount("hardening-at12-leader");
    String bucket = storageProperties.bucket();

    // Unrelated score whose ScorePart ID must be rejected on another score's version.
    UUID otherGroupId = org.createOrchestra(leader, "오케스트라-Hardening-AT-12-other-" + Ids.next());
    UUID otherScoreId = scores.createScore(leader, otherGroupId, "다른-악보");
    UUID foreignPartId = scores.createScorePart(leader, otherScoreId, "Foreign Part");

    // 1. Foreign scorePartId belonging to another score.
    DraftFixture d1 = createRunningTwoPartDraft(leader, "Hardening-AT-12-foreign");
    Artifact foreignArtifact =
        NotationJsonFixtures.twoPartStandard(
            d1.jobId(), d1.versionId(), d1.fileId(), d1.part1Id(), foreignPartId);
    String p1 = NotationJsonFixtures.attemptPrefix(d1.versionId(), d1.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p1, foreignArtifact);
    assertInvalidResultFailsCleanly(leader, d1, foreignArtifact.toEventResult(bucket, p1));

    // 2. Duplicate scorePartId (same ScorePart ID twice).
    DraftFixture d2 = createRunningTwoPartDraft(leader, "Hardening-AT-12-dup");
    Artifact duplicateArtifact =
        NotationJsonFixtures.twoPartStandard(
            d2.jobId(), d2.versionId(), d2.fileId(), d2.part1Id(), d2.part1Id());
    String p2 = NotationJsonFixtures.attemptPrefix(d2.versionId(), d2.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p2, duplicateArtifact);
    assertInvalidResultFailsCleanly(leader, d2, duplicateArtifact.toEventResult(bucket, p2));

    // 3. Missing scorePartId.
    DraftFixture d3 = createRunningTwoPartDraft(leader, "Hardening-AT-12-missing");
    Artifact base3 = twoPartStandard(d3);
    ObjectNode node3 = NotationJsonFixtures.parseObject(base3.bytes());
    ((ObjectNode) node3.get("parts").get(0)).remove("scorePartId");
    ((ObjectNode) node3.get("parts").get(1)).remove("scorePartId");
    Artifact missingArtifact = NotationJsonFixtures.fromNode(node3, base3.summary());
    String p3 = NotationJsonFixtures.attemptPrefix(d3.versionId(), d3.jobId(), 1);
    NotationJsonFixtures.putAttemptOutputs(storage, p3, missingArtifact);
    assertInvalidResultFailsCleanly(leader, d3, missingArtifact.toEventResult(bucket, p3));
  }

  private static Artifact twoPartStandard(DraftFixture draft) {
    return NotationJsonFixtures.twoPartStandard(
        draft.jobId(), draft.versionId(), draft.fileId(), draft.part1Id(), draft.part2Id());
  }

  private void assertInvalidResultFailsCleanly(
      Account leader, DraftFixture draft, Map<String, Object> result) throws Exception {
    List<Map<String, Object>> outboxBefore = outboxRows(draft.jobId());
    Instant startedAt = NOW.plusSeconds(1);

    assertThat(
            jobService.onEvent(
                succeededEvent(
                    draft.jobId(),
                    draft.versionId(),
                    1,
                    startedAt,
                    startedAt.plusSeconds(15),
                    result)))
        .isEqualTo(EventResult.APPLIED);

    JobView after = JobView.of(jobService.get(draft.jobId()));
    assertThat(after.status()).isEqualTo(JobStatus.FAILED);
    assertThat(after.errorCode()).isEqualTo(JobService.RESULT_INVALID_ERROR_CODE);
    assertThat(after.finishedAt()).isEqualTo(NOW);
    assertThat(after.resultRef()).isNull();

    assertThat(measures.countByVersionId(draft.versionId())).isZero();
    assertThat(elements.findByVersionId(draft.versionId())).isEmpty();
    assertThat(outboxRows(draft.jobId())).isEqualTo(outboxBefore);

    mvc.perform(
            get("/api/v1/score-versions/" + draft.versionId()).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.readiness").value("READ_ONLY"))
        .andExpect(jsonPath("$.uncertainElementCount").value(0));
  }

  private DraftFixture createRunningTwoPartDraft(Account leader, String label) throws Exception {
    DraftFixture draft = createTwoPartDraftWithFile(leader, label);
    Instant startedAt = NOW.plusSeconds(1);
    assertThat(
            jobService.onEvent(
                startedEvent(draft.jobId(), draft.versionId(), 1, startedAt, startedAt)))
        .isEqualTo(EventResult.APPLIED);
    JobView running = JobView.of(jobService.get(draft.jobId()));
    assertThat(running.status()).isEqualTo(JobStatus.RUNNING);
    assertThat(running.attempt()).isEqualTo(1);
    return draft;
  }

  private DraftFixture createTwoPartDraftWithFile(Account leader, String label) throws Exception {
    UUID groupId = org.createOrchestra(leader, "오케스트라-" + label + "-" + Ids.next());
    UUID scoreId = scores.createScore(leader, groupId, "악보-" + label);
    UUID part1Id = scores.createScorePart(leader, scoreId, "Part 1");
    UUID part2Id = scores.createScorePart(leader, scoreId, "Part 2");
    UUID versionId = versions.createFirstDraft(leader, scoreId);
    UUID fileId = uploadAndRegisterPngFileOrderZero(leader, versionId);
    ProcessingJob job = jobService.latest(JobType.RECOGNITION, versionId).orElseThrow();
    return new DraftFixture(scoreId, part1Id, part2Id, versionId, fileId, job.getId());
  }

  private UUID uploadAndRegisterPngFileOrderZero(Account author, UUID versionId) throws Exception {
    byte[] payload = pngBytes(256);
    String uploadUrlBody =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/score-files/upload-urls")
                    .with(bearer(author.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                            + "\"byteSize\":"
                            + payload.length
                            + ",\"fileOrder\":0}]"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode issued = objectMapper.readTree(uploadUrlBody).get(0);
    URI uploadUrl = URI.create(issued.get("uploadUrl").asString());
    String objectKey = issued.get("objectKey").asString();

    HttpResponse<Void> putResponse =
        http.send(
            HttpRequest.newBuilder(uploadUrl)
                .header("Content-Type", "image/png")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build(),
            HttpResponse.BodyHandlers.discarding());
    assertThat(putResponse.statusCode()).isEqualTo(200);

    String registeredBody =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/score-files")
                    .with(bearer(author.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "[{\"objectKey\":\""
                            + objectKey
                            + "\",\"fileType\":\"IMAGE\",\"fileOrder\":0}]"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode registered = objectMapper.readTree(registeredBody).get(0);
    return UUID.fromString(registered.get("fileId").asString());
  }

  private List<Map<String, Object>> outboxRows(UUID jobId) {
    return jdbc.queryForList(
        "SELECT outbox_id, job_id, attempt, delay_seconds, created_at, published_at"
            + " FROM job_outbox WHERE job_id = ?"
            + " ORDER BY created_at, outbox_id",
        jobId);
  }

  private static byte[] pngBytes(int length) {
    byte[] bytes = new byte[length];
    System.arraycopy(PNG_SIGNATURE, 0, bytes, 0, PNG_SIGNATURE.length);
    Arrays.fill(bytes, PNG_SIGNATURE.length, length, (byte) 0x2A);
    return bytes;
  }

  private static JobEvent startedEvent(
      UUID jobId, UUID versionId, int attempt, Instant startedAt, Instant occurredAt) {
    return new JobEvent(
        jobId,
        JobType.RECOGNITION,
        versionId,
        attempt,
        JobEventType.STARTED,
        WORKER_VERSION,
        startedAt,
        occurredAt,
        null,
        null);
  }

  private static JobEvent succeededEvent(
      UUID jobId,
      UUID versionId,
      int attempt,
      Instant startedAt,
      Instant occurredAt,
      Map<String, Object> result) {
    return new JobEvent(
        jobId,
        JobType.RECOGNITION,
        versionId,
        attempt,
        JobEventType.SUCCEEDED,
        WORKER_VERSION,
        startedAt,
        occurredAt,
        result,
        null);
  }

  private static JobEvent failedEvent(
      UUID jobId,
      UUID versionId,
      int attempt,
      Instant startedAt,
      Instant occurredAt,
      String code,
      boolean retryable) {
    return new JobEvent(
        jobId,
        JobType.RECOGNITION,
        versionId,
        attempt,
        JobEventType.FAILED,
        WORKER_VERSION,
        startedAt,
        occurredAt,
        null,
        new JobError(code, retryable));
  }

  private record DraftFixture(
      UUID scoreId, UUID part1Id, UUID part2Id, UUID versionId, UUID fileId, UUID jobId) {}
}
