package com.thewings.orci.support;

import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.jobs.JobOutcome;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.notation.ElementType;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElement;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.notation.RecognitionStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Test-only helper for seeding recognized measures and musical elements and completing the {@code
 * RECOGNITION} job through the production {@link JobService#succeed} transition (Contract C8).
 */
public final class RecognitionFixtures {

  /** Worker version recorded by fixture recognition completions. */
  public static final String FIXTURE_WORKER_VERSION = JobFixtures.FIXTURE_WORKER_VERSION;

  /** Default source position JSON object used by convenience element builders. */
  public static final Map<String, Object> DEFAULT_SOURCE_POSITION =
      Map.of("page", 0, "x", 10, "y", 20);

  private final MeasureRepository measures;
  private final MusicElementRepository elements;
  private final JobService jobService;
  private final JsonPayloads jsonPayloads;

  /** Creates recognition fixtures backed by repositories, {@code jobService} and JSON mapper. */
  public RecognitionFixtures(
      MeasureRepository measures,
      MusicElementRepository elements,
      JobService jobService,
      JsonPayloads jsonPayloads) {
    this.measures = Objects.requireNonNull(measures, "measures");
    this.elements = Objects.requireNonNull(elements, "elements");
    this.jobService = Objects.requireNonNull(jobService, "jobService");
    this.jsonPayloads = Objects.requireNonNull(jsonPayloads, "jsonPayloads");
  }

  /**
   * Inserts all measures and elements described by {@code spec} for {@code versionId} and succeeds
   * the version's {@code RECOGNITION} job through {@link JobService}. If no {@code RECOGNITION} job
   * exists yet on {@code versionId}, one is submitted first.
   */
  public Result complete(UUID versionId, Spec spec) {
    Objects.requireNonNull(versionId, "versionId");
    Objects.requireNonNull(spec, "spec");

    Result seeded = seedMeasuresAndElements(versionId, spec);
    ProcessingJob job =
        jobService
            .latest(JobType.RECOGNITION, versionId)
            .orElseGet(() -> jobService.submit(JobType.RECOGNITION, versionId, null));
    if (!job.isTerminal()) {
      String resultRef = "recognition/" + versionId + "/" + job.getId() + "/1/";
      jobService.succeed(job.getId(), new JobOutcome(resultRef, FIXTURE_WORKER_VERSION, Map.of()));
    }
    return seeded;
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
              measureSpec.playOrder());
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
