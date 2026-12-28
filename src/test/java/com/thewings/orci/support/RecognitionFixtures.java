package com.thewings.orci.support;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.infra.s3.StorageProperties;
import com.thewings.orci.jobs.EventResult;
import com.thewings.orci.jobs.JobEvent;
import com.thewings.orci.jobs.JobEventType;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.notation.ElementType;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElement;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.notation.RecognitionStatus;
import com.thewings.orci.score.ScorePart;
import com.thewings.orci.score.ScorePartRepository;
import com.thewings.orci.score.ScoreVersionRepository;
import com.thewings.orci.support.NotationJsonFixtures.Artifact;
import com.thewings.orci.support.NotationJsonFixtures.ElementInput;
import com.thewings.orci.support.NotationJsonFixtures.MeasureInput;
import com.thewings.orci.support.NotationJsonFixtures.PartInput;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Test-only helper for completing {@code RECOGNITION} jobs through the production {@link
 * JobService#onEvent} and {@link com.thewings.orci.notation.recognition.RecognitionResultHandler}
 * pipeline (Contract C8).
 */
public final class RecognitionFixtures {

  /** Worker version recorded by fixture recognition completions. */
  public static final String FIXTURE_WORKER_VERSION = JobFixtures.FIXTURE_WORKER_VERSION;

  /** Default source position JSON object used by convenience element builders. */
  public static final Map<String, Object> DEFAULT_SOURCE_POSITION =
      Map.of("page", 0, "x", 10, "y", 20);

  /** Source position that every measure made by these fixtures is stored with. */
  public static final Map<String, Object> DEFAULT_MEASURE_SOURCE_POSITION =
      Map.of(
          "fileOrder",
          0,
          "page",
          0,
          "bbox",
          Map.of("x", 210, "y", 480, "width", 520, "height", 180));

  private static final Map<JobService, SupportContext> CONTEXTS =
      Collections.synchronizedMap(new IdentityHashMap<>());

  private final MeasureRepository measures;
  private final MusicElementRepository elements;
  private final JobService jobService;
  private final JsonPayloads jsonPayloads;
  private final SupportContext explicitContext;

  /** Creates recognition fixtures backed by repositories, {@code jobService} and JSON mapper. */
  public RecognitionFixtures(
      MeasureRepository measures,
      MusicElementRepository elements,
      JobService jobService,
      JsonPayloads jsonPayloads) {
    this(measures, elements, jobService, jsonPayloads, null);
  }

  private RecognitionFixtures(
      MeasureRepository measures,
      MusicElementRepository elements,
      JobService jobService,
      JsonPayloads jsonPayloads,
      SupportContext explicitContext) {
    this.measures = Objects.requireNonNull(measures, "measures");
    this.elements = Objects.requireNonNull(elements, "elements");
    this.jobService = Objects.requireNonNull(jobService, "jobService");
    this.jsonPayloads = Objects.requireNonNull(jsonPayloads, "jsonPayloads");
    this.explicitContext = explicitContext;
  }

  /**
   * Builds a valid section 5.5 {@code notation.json} from {@code spec}, uploads it under the
   * attempt's result prefix, and drives the version's {@code RECOGNITION} job to {@code SUCCEEDED}
   * through {@link JobService#onEvent} so {@code RecognitionResultHandler} validates and loads the
   * measures and elements. If no {@code RECOGNITION} job exists yet on {@code versionId}, one is
   * submitted first.
   *
   * <p>Post-recognition states that a worker cannot emit in {@code notation.json} ({@link
   * MeasureSpec#excluded()} and {@link RecognitionStatus#CORRECTED}/{@link
   * RecognitionStatus#USER_ADDED}) are applied immediately after the job succeeds. Returned lists
   * follow the exact order of {@code spec}.
   */
  public Result complete(UUID versionId, Spec spec) {
    Objects.requireNonNull(versionId, "versionId");
    Objects.requireNonNull(spec, "spec");

    SupportContext context = resolveContext();
    ProcessingJob job =
        jobService
            .latest(JobType.RECOGNITION, versionId)
            .orElseGet(() -> jobService.submit(JobType.RECOGNITION, versionId, null));
    if (job.isTerminal()) {
      throw new IllegalStateException(
          "RECOGNITION job %s is already terminal: %s".formatted(job.getId(), job.getStatus()));
    }

    int attempt = job.getStatus() == JobStatus.QUEUED ? job.getAttempt() + 1 : job.getAttempt();
    if (attempt < 1) {
      throw new IllegalStateException(
          "Unexpected attempt %d for job %s in status %s"
              .formatted(attempt, job.getId(), job.getStatus()));
    }

    UUID scoreId =
        context
            .scoreVersions()
            .findScoreIdById(versionId)
            .orElseThrow(() -> new IllegalStateException("ScoreVersion not found: " + versionId));
    List<ScorePart> parts = context.scoreParts().findByScoreIdOrderByIdAsc(scoreId);
    if (parts.isEmpty()) {
      throw new IllegalStateException("Score %s has no ScorePart rows".formatted(scoreId));
    }

    List<PartInput> partInputs = buildPartInputs(parts, spec);
    Artifact notation =
        NotationJsonFixtures.fromParts(job.getId(), versionId, Ids.next(), partInputs);
    String prefix = NotationJsonFixtures.attemptPrefix(versionId, job.getId(), attempt);
    NotationJsonFixtures.putAttemptOutputs(context.storage(), prefix, notation);

    Instant eventTime = job.getRequestedAt();
    if (job.getStatus() == JobStatus.QUEUED) {
      EventResult started =
          jobService.onEvent(
              new JobEvent(
                  job.getId(),
                  JobType.RECOGNITION,
                  versionId,
                  attempt,
                  JobEventType.STARTED,
                  FIXTURE_WORKER_VERSION,
                  eventTime,
                  eventTime,
                  null,
                  null));
      if (started != EventResult.APPLIED) {
        throw new IllegalStateException("STARTED event was not applied: " + started);
      }
    }

    EventResult succeeded =
        jobService.onEvent(
            new JobEvent(
                job.getId(),
                JobType.RECOGNITION,
                versionId,
                attempt,
                JobEventType.SUCCEEDED,
                FIXTURE_WORKER_VERSION,
                eventTime,
                eventTime,
                notation.toEventResult(context.bucket(), prefix),
                null));
    if (succeeded != EventResult.APPLIED) {
      throw new IllegalStateException("SUCCEEDED event was not applied: " + succeeded);
    }

    ProcessingJob finished = jobService.get(job.getId());
    if (finished.getStatus() != JobStatus.SUCCEEDED) {
      throw new IllegalStateException(
          "Expected RECOGNITION job %s to SUCCEED, got %s (errorCode=%s)"
              .formatted(finished.getId(), finished.getStatus(), finished.getErrorCode()));
    }

    return collectAndApplyPostRecognitionEdits(versionId, spec);
  }

  /**
   * Inserts all measures and elements described by {@code spec} for {@code versionId} without
   * changing any {@code ProcessingJob} state (useful for testing {@code RECOGNIZING} guards).
   */
  public Result seedMeasuresAndElements(UUID versionId, Spec spec) {
    Objects.requireNonNull(versionId, "versionId");
    Objects.requireNonNull(spec, "spec");

    List<Measure> savedMeasures = new ArrayList<>(spec.measures().size());
    List<MusicElement> savedElements = new ArrayList<>();

    for (MeasureSpec measureSpec : spec.measures()) {
      Measure measure =
          new Measure(
              versionId,
              measureSpec.scorePartId(),
              measureSpec.stableKey(),
              measureSpec.displayNumber(),
              measureSpec.playOrder(),
              jsonPayloads.write(DEFAULT_MEASURE_SOURCE_POSITION));
      if (measureSpec.excluded()) {
        measure.exclude();
      }
      measures.saveAndFlush(measure);
      savedMeasures.add(measure);

      for (ElementSpec elementSpec : measureSpec.elements()) {
        MusicElement element =
            new MusicElement(
                measure.getId(),
                elementSpec.stableKey(),
                elementSpec.elementType(),
                elementSpec.beatOffset(),
                elementSpec.duration(),
                jsonPayloads.write(elementSpec.valuePayload()),
                jsonPayloads.write(elementSpec.sourcePosition()),
                elementSpec.recognitionStatus());
        elements.saveAndFlush(element);
        savedElements.add(element);
      }
    }

    return new Result(List.copyOf(savedMeasures), List.copyOf(savedElements));
  }

  private List<PartInput> buildPartInputs(List<ScorePart> scoreParts, Spec spec) {
    Map<UUID, List<MeasureSpec>> measuresByPart = new HashMap<>();
    for (ScorePart part : scoreParts) {
      measuresByPart.put(part.getId(), new ArrayList<>());
    }
    for (MeasureSpec measureSpec : spec.measures()) {
      List<MeasureSpec> bucket = measuresByPart.get(measureSpec.scorePartId());
      if (bucket == null) {
        throw new IllegalArgumentException(
            "MeasureSpec references unknown scorePartId: " + measureSpec.scorePartId());
      }
      bucket.add(measureSpec);
    }

    List<PartInput> partInputs = new ArrayList<>(scoreParts.size());
    for (int partIndex = 0; partIndex < scoreParts.size(); partIndex++) {
      ScorePart scorePart = scoreParts.get(partIndex);
      List<MeasureInput> measureInputs = new ArrayList<>();
      for (MeasureSpec measureSpec : measuresByPart.get(scorePart.getId())) {
        List<ElementInput> elementInputs = new ArrayList<>();
        for (ElementSpec elementSpec : measureSpec.elements()) {
          if (elementSpec.recognitionStatus() == RecognitionStatus.USER_ADDED) {
            continue;
          }
          RecognitionStatus workerStatus =
              elementSpec.recognitionStatus() == RecognitionStatus.UNCERTAIN
                  ? RecognitionStatus.UNCERTAIN
                  : RecognitionStatus.RECOGNIZED;
          elementInputs.add(
              new ElementInput(
                  elementSpec.stableKey(),
                  elementSpec.elementType(),
                  elementSpec.beatOffset(),
                  elementSpec.duration(),
                  elementSpec.valuePayload(),
                  elementSpec.sourcePosition(),
                  workerStatus));
        }
        measureInputs.add(
            new MeasureInput(
                measureSpec.stableKey(),
                measureSpec.displayNumber(),
                measureSpec.playOrder(),
                elementInputs));
      }
      partInputs.add(
          new PartInput(partIndex, scorePart.getId(), scorePart.getPartName(), measureInputs));
    }
    return partInputs;
  }

  private Result collectAndApplyPostRecognitionEdits(UUID versionId, Spec spec) {
    Map<MeasureLookupKey, Measure> loadedMeasures = new HashMap<>();
    for (Measure measure :
        measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(versionId)) {
      loadedMeasures.put(
          new MeasureLookupKey(measure.getScorePartId(), measure.getStableKey()), measure);
    }

    Map<ElementLookupKey, MusicElement> loadedElements = new HashMap<>();
    for (MusicElement element : elements.findByVersionId(versionId)) {
      loadedElements.put(
          new ElementLookupKey(element.getMeasureId(), element.getStableKey()), element);
    }

    List<Measure> orderedMeasures = new ArrayList<>(spec.measures().size());
    List<MusicElement> orderedElements = new ArrayList<>();

    for (MeasureSpec measureSpec : spec.measures()) {
      Measure measure =
          loadedMeasures.get(
              new MeasureLookupKey(measureSpec.scorePartId(), measureSpec.stableKey()));
      if (measure == null) {
        throw new IllegalStateException(
            "Loaded measure not found for (%s, %s)"
                .formatted(measureSpec.scorePartId(), measureSpec.stableKey()));
      }
      if (measureSpec.excluded()) {
        measure.exclude();
        measure = measures.saveAndFlush(measure);
      }
      orderedMeasures.add(measure);

      for (ElementSpec elementSpec : measureSpec.elements()) {
        MusicElement element;
        if (elementSpec.recognitionStatus() == RecognitionStatus.USER_ADDED) {
          element =
              elements.saveAndFlush(
                  new MusicElement(
                      measure.getId(),
                      elementSpec.stableKey(),
                      elementSpec.elementType(),
                      elementSpec.beatOffset(),
                      elementSpec.duration(),
                      jsonPayloads.write(elementSpec.valuePayload()),
                      jsonPayloads.write(elementSpec.sourcePosition()),
                      RecognitionStatus.USER_ADDED));
        } else {
          element =
              loadedElements.get(new ElementLookupKey(measure.getId(), elementSpec.stableKey()));
          if (element == null) {
            throw new IllegalStateException(
                "Loaded element not found for (%s, %s)"
                    .formatted(measure.getId(), elementSpec.stableKey()));
          }
          if (elementSpec.recognitionStatus() == RecognitionStatus.CORRECTED) {
            element.correct(null, null, null);
            element = elements.saveAndFlush(element);
          }
        }
        orderedElements.add(element);
      }
    }

    return new Result(List.copyOf(orderedMeasures), List.copyOf(orderedElements));
  }

  private SupportContext resolveContext() {
    if (explicitContext != null) {
      return explicitContext;
    }
    SupportContext context = CONTEXTS.get(jobService);
    if (context == null) {
      throw new IllegalStateException(
          "No Spring test storage/score context registered for this JobService");
    }
    return context;
  }

  private record MeasureLookupKey(UUID scorePartId, String stableKey) {}

  private record ElementLookupKey(UUID measureId, String stableKey) {}

  private record SupportContext(
      StorageFixtures storage,
      String bucket,
      ScoreVersionRepository scoreVersions,
      ScorePartRepository scoreParts) {}

  /**
   * Registers the running Spring test context's storage and score repositories per {@link
   * JobService}.
   */
  @Component
  static final class ContextRegistrar {

    ContextRegistrar(
        ObjectProvider<JobService> jobServiceProvider,
        ObjectProvider<S3Client> s3ClientProvider,
        ObjectProvider<StorageProperties> storagePropertiesProvider,
        ObjectProvider<ScoreVersionRepository> scoreVersionsProvider,
        ObjectProvider<ScorePartRepository> scorePartsProvider) {
      JobService jobService = jobServiceProvider.getIfAvailable();
      S3Client s3Client = s3ClientProvider.getIfAvailable();
      StorageProperties storageProperties = storagePropertiesProvider.getIfAvailable();
      ScoreVersionRepository scoreVersions = scoreVersionsProvider.getIfAvailable();
      ScorePartRepository scoreParts = scorePartsProvider.getIfAvailable();
      if (jobService != null
          && s3Client != null
          && storageProperties != null
          && scoreVersions != null
          && scoreParts != null) {
        CONTEXTS.put(
            jobService,
            new SupportContext(
                new StorageFixtures(s3Client, storageProperties),
                storageProperties.bucket(),
                scoreVersions,
                scoreParts));
      }
    }
  }

  /** Specification of measures and elements to insert for one score version. */
  public record Spec(List<MeasureSpec> measures) {

    /** Creates a spec from the given measures. */
    public static Spec of(MeasureSpec... measures) {
      return new Spec(List.of(measures));
    }
  }

  /** Specification of one measure and its child elements. */
  public record MeasureSpec(
      UUID scorePartId,
      String stableKey,
      String displayNumber,
      int playOrder,
      boolean excluded,
      List<ElementSpec> elements) {

    /** Creates an included measure spec. */
    public static MeasureSpec of(
        UUID scorePartId,
        String stableKey,
        String displayNumber,
        int playOrder,
        ElementSpec... elements) {
      return new MeasureSpec(
          scorePartId, stableKey, displayNumber, playOrder, false, List.of(elements));
    }

    /** Creates an excluded measure spec. */
    public static MeasureSpec excluded(
        UUID scorePartId,
        String stableKey,
        String displayNumber,
        int playOrder,
        ElementSpec... elements) {
      return new MeasureSpec(
          scorePartId, stableKey, displayNumber, playOrder, true, List.of(elements));
    }
  }

  /** Specification of one musical element inside a measure. */
  public record ElementSpec(
      String stableKey,
      ElementType elementType,
      double beatOffset,
      double duration,
      Map<String, Object> valuePayload,
      Map<String, Object> sourcePosition,
      RecognitionStatus recognitionStatus) {

    /** Creates a {@code NOTE} element spec with default source position. */
    public static ElementSpec note(
        String stableKey,
        double beatOffset,
        double duration,
        Map<String, Object> valuePayload,
        RecognitionStatus recognitionStatus) {
      return new ElementSpec(
          stableKey,
          ElementType.NOTE,
          beatOffset,
          duration,
          valuePayload,
          DEFAULT_SOURCE_POSITION,
          recognitionStatus);
    }

    /** Creates a {@code SYMBOL} element spec with zero duration and default source position. */
    public static ElementSpec symbol(
        String stableKey,
        double beatOffset,
        Map<String, Object> valuePayload,
        RecognitionStatus recognitionStatus) {
      return new ElementSpec(
          stableKey,
          ElementType.SYMBOL,
          beatOffset,
          0.0,
          valuePayload,
          DEFAULT_SOURCE_POSITION,
          recognitionStatus);
    }
  }

  /** Persisted measures and elements created by a fixture call. */
  public record Result(List<Measure> measures, List<MusicElement> elements) {}
}
