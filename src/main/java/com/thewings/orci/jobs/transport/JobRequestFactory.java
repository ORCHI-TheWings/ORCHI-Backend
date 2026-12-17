package com.thewings.orci.jobs.transport;

import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.JobView;
import com.thewings.orci.jobs.spi.JobInputSource;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.ObjectMapper;

/**
 * Serializes AI integration specification section 5.1 {@code JobRequest} (schema version 2)
 * messages from an outbox attempt, a {@link JobView}, and the registered {@link JobInputSource} for
 * the job's type.
 */
public class JobRequestFactory {

  /** Contract schema version produced by this factory. */
  public static final int SCHEMA_VERSION = 2;

  private final Map<JobType, JobInputSource> inputSources;
  private final ObjectMapper objectMapper;
  private final AiRoute route;
  private final String outputBucket;

  /**
   * Creates a factory wired with all available {@link JobInputSource} beans.
   *
   * @param inputSources type-specific payload input providers
   * @param objectMapper JSON serializer
   * @param route recognition route ({@link AiRoute#DIRECT} or {@link AiRoute#RESTORE})
   * @param outputBucket object storage bucket where workers write attempt outputs
   */
  public JobRequestFactory(
      List<JobInputSource> inputSources,
      ObjectMapper objectMapper,
      AiRoute route,
      String outputBucket) {
    Objects.requireNonNull(inputSources, "inputSources");
    this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    this.route = Objects.requireNonNull(route, "route");
    if (outputBucket == null || outputBucket.isBlank()) {
      throw new IllegalArgumentException("outputBucket must not be blank");
    }
    this.outputBucket = outputBucket;

    Map<JobType, JobInputSource> byType = new EnumMap<>(JobType.class);
    for (JobInputSource source : inputSources) {
      JobType type = Objects.requireNonNull(source.type(), "source.type()");
      if (byType.put(type, source) != null) {
        throw new IllegalStateException("Duplicate JobInputSource for " + type);
      }
    }
    this.inputSources = Map.copyOf(byType);
  }

  /** Returns the configured recognition route. */
  public AiRoute route() {
    return route;
  }

  /**
   * Returns the target queue role for {@code jobType}.
   *
   * @throws IllegalArgumentException if {@code jobType} has no configured request queue
   */
  public QueueRole targetQueue(JobType jobType) {
    Objects.requireNonNull(jobType, "jobType");
    if (jobType == JobType.RECOGNITION) {
      return route.targetQueue();
    }
    throw new IllegalArgumentException("Unsupported job type for queue dispatch: " + jobType);
  }

  /**
   * Builds a JSON-encoded {@code JobRequest} for {@code job} and 1-based {@code attempt}.
   *
   * @param job job snapshot
   * @param attempt 1-based attempt number from the outbox row
   * @return serialized {@code JobRequest} JSON
   */
  public String create(JobView job, int attempt) {
    Objects.requireNonNull(job, "job");
    if (attempt < 1) {
      throw new IllegalArgumentException("attempt must be >= 1");
    }
    JobInputSource source = inputSources.get(job.type());
    if (source == null) {
      throw new IllegalStateException("No JobInputSource registered for " + job.type());
    }

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("mode", route.name());
    Map<String, Object> typeInput =
        Objects.requireNonNull(source.input(job.versionId()), "input source result");
    payload.putAll(typeInput);

    Map<String, Object> output = new LinkedHashMap<>();
    output.put("bucket", outputBucket);
    output.put("prefix", outputPrefix(job, attempt));
    payload.put("output", output);

    Map<String, Object> request = new LinkedHashMap<>();
    request.put("schemaVersion", SCHEMA_VERSION);
    request.put("jobId", job.jobId().toString());
    request.put("jobType", job.type().name());
    request.put("versionId", job.versionId().toString());
    request.put("attempt", attempt);
    request.put("requestedAt", job.requestedAt().toString());
    request.put("payload", payload);

    return objectMapper.writeValueAsString(request);
  }

  private static String outputPrefix(JobView job, int attempt) {
    if (job.type() == JobType.RECOGNITION) {
      return "recognition/" + job.versionId() + "/" + job.jobId() + "/" + attempt + "/";
    }
    throw new IllegalArgumentException("Unsupported job type for output prefix: " + job.type());
  }
}
