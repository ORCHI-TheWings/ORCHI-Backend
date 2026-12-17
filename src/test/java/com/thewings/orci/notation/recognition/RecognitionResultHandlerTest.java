package com.thewings.orci.notation.recognition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.storage.ObjectStore;
import com.thewings.orci.common.storage.ObjectTooLargeException;
import com.thewings.orci.common.storage.StorageException;
import com.thewings.orci.jobs.JobOutcome;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.JobView;
import com.thewings.orci.jobs.ResultInvalidException;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.score.ScorePartRepository;
import com.thewings.orci.score.ScoreVersionRepository;
import com.thewings.orci.support.NotationJsonFixtures;
import com.thewings.orci.support.NotationJsonFixtures.Artifact;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Unit tests for {@link RecognitionResultProperties} and {@link RecognitionResultHandler} edge
 * cases.
 */
class RecognitionResultHandlerTest {

  private static final Instant NOW = Instant.parse("2026-11-05T09:00:00Z");

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner().withUserConfiguration(RecognitionResultConfig.class);

  private ObjectStore objectStore;
  private ObjectMapper objectMapper;
  private ScoreVersionRepository scoreVersions;
  private ScorePartRepository scoreParts;
  private MeasureRepository measures;
  private MusicElementRepository elements;
  private RecognitionResultHandler handler;

  @BeforeEach
  void setUp() {
    objectStore = mock(ObjectStore.class);
    objectMapper = new ObjectMapper();
    scoreVersions = mock(ScoreVersionRepository.class);
    scoreParts = mock(ScorePartRepository.class);
    measures = mock(MeasureRepository.class);
    elements = mock(MusicElementRepository.class);
    handler =
        new RecognitionResultHandler(
            objectStore,
            objectMapper,
            scoreVersions,
            scoreParts,
            measures,
            elements,
            new RecognitionResultProperties(DataSize.ofMegabytes(10)));
  }

  @Test
  void bindsDefaultAndOverriddenNotationMaxBytes() {
    contextRunner.run(
        context -> {
          RecognitionResultProperties defaults = context.getBean(RecognitionResultProperties.class);
          assertThat(defaults.notationMaxBytes()).isEqualTo(DataSize.ofMegabytes(10));
          assertThat(defaults.maxBytes()).isEqualTo(10L * 1024L * 1024L);
          assertThat(defaults.isNotationMaxBytesPositive()).isTrue();
        });

    contextRunner
        .withPropertyValues("orci.ai.notation-max-bytes=1MB")
        .run(
            context -> {
              RecognitionResultProperties custom =
                  context.getBean(RecognitionResultProperties.class);
              assertThat(custom.notationMaxBytes()).isEqualTo(DataSize.ofMegabytes(1));
              assertThat(custom.maxBytes()).isEqualTo(1024L * 1024L);
            });

    assertThat(new RecognitionResultProperties(DataSize.ofBytes(0)).isNotationMaxBytesPositive())
        .isFalse();
  }

  @Test
  void rejectsObjectTooLargeEvenWhenEventUnderReportsByteSize() {
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    JobView job = runningJob(jobId, versionId, 1);
    String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact notation = NotationJsonFixtures.twoPartStandard(jobId, versionId, fileId);
    Map<String, Object> result = notation.toEventResult("orci", prefix);

    when(objectStore.read(eq(prefix + "notation.json"), anyLong()))
        .thenThrow(new ObjectTooLargeException(prefix + "notation.json", 10L * 1024L * 1024L));

    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", result)))
        .isInstanceOf(ResultInvalidException.class)
        .hasCauseInstanceOf(ObjectTooLargeException.class);
    verifyNoInteractions(measures, elements);
  }

  @Test
  void rejectsInvalidSchemaVersionVersionIdElementUsrKeyAndWorkerStatuses() {
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    JobView job = runningJob(jobId, versionId, 1);
    String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base = NotationJsonFixtures.twoPartStandard(jobId, versionId, fileId);

    // 1. Wrong schemaVersion
    ObjectNode wrongSchema = NotationJsonFixtures.parseObject(base.bytes());
    wrongSchema.put("schemaVersion", 1);
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(wrongSchema, base.summary()));

    // 2. Wrong versionId
    ObjectNode wrongVersion = NotationJsonFixtures.parseObject(base.bytes());
    wrongVersion.put("versionId", Ids.next().toString());
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(wrongVersion, base.summary()));

    // 3. Element stableKey starts with usr-
    ObjectNode usrElement = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) usrElement.get("parts").get(0).get("measures").get(0).get("elements").get(0))
        .put("stableKey", "usr-123");
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(usrElement, base.summary()));

    // 4. Worker emits CORRECTED recognitionStatus (backend-only)
    ObjectNode correctedStatus = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) correctedStatus.get("parts").get(0).get("measures").get(0).get("elements").get(0))
        .put("recognitionStatus", "CORRECTED");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(correctedStatus, base.summary()));

    // 5. Key outside attempt prefix
    Map<String, Object> badKeyResult = base.toEventResult("orci", prefix);
    @SuppressWarnings("unchecked")
    Map<String, Object> notationRef = (Map<String, Object>) badKeyResult.get("notation");
    notationRef.put("key", "recognition/other/notation.json");
    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", badKeyResult)))
        .isInstanceOf(ResultInvalidException.class);
  }

  @Test
  void onFailedDeletesAllAttemptPrefixesBestEffortEvenWhenOneFails() {
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    JobView job = runningJob(jobId, versionId, 3);
    String p1 = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    final String p2 = NotationJsonFixtures.attemptPrefix(versionId, jobId, 2);
    final String p3 = NotationJsonFixtures.attemptPrefix(versionId, jobId, 3);

    doThrow(new StorageException("transient s3 error")).when(objectStore).deletePrefix(p1);

    handler.onFailed(job, "pipeline_error");

    verify(objectStore).deletePrefix(p1);
    verify(objectStore).deletePrefix(p2);
    verify(objectStore).deletePrefix(p3);
  }

  private void assertInvalidMutation(JobView job, String prefix, Artifact mutated) {
    when(objectStore.read(eq(prefix + "notation.json"), anyLong())).thenReturn(mutated.bytes());
    Map<String, Object> result = mutated.toEventResult("orci", prefix);
    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", result)))
        .isInstanceOf(ResultInvalidException.class);
    verifyNoInteractions(measures, elements);
  }

  private static JobView runningJob(UUID jobId, UUID versionId, int attempt) {
    return new JobView(
        jobId,
        JobType.RECOGNITION,
        versionId,
        JobStatus.RUNNING,
        attempt,
        null,
        NOW,
        NOW,
        null,
        null,
        null,
        "orci-ai-worker/0.2.0 recognition/0.1.0");
  }
}
