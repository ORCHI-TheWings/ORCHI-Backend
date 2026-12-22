package com.thewings.orchi.support;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.jobs.transport.JobQueue;
import com.thewings.orchi.jobs.transport.QueueMessage;
import com.thewings.orchi.jobs.transport.QueueRole;
import com.thewings.orchi.notation.ElementType;
import com.thewings.orchi.notation.RecognitionStatus;
import com.thewings.orchi.support.NotationJsonFixtures.Artifact;
import com.thewings.orchi.support.NotationJsonFixtures.ElementInput;
import com.thewings.orchi.support.NotationJsonFixtures.MeasureInput;
import com.thewings.orchi.support.NotationJsonFixtures.PartInput;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * In-test fake recognition worker that follows AI integration specification section 6.3 (direct
 * route): polls {@link QueueRole#RECOGNITION}, sends {@code STARTED}, writes the three result
 * artifacts under {@code output.prefix}, sends {@code SUCCEEDED}, and deletes the request message.
 *
 * <p>Versions registered via {@link #failFirstAttemptFor(UUID)} simulate a retryable first-attempt
 * failure: they upload only one partial artifact ({@code score.musicxml}), send {@code FAILED}
 * ({@code pipeline_error}, {@code retryable: true}), and delete the request message.
 */
public final class FakeWorker implements AutoCloseable {

  /** Worker version string reported in every emitted {@code JobEvent} (MVP spec §7.3). */
  public static final String WORKER_VERSION = "orchi-ai-worker/0.2.0 recognition/0.1.0";

  /** Total measures produced per successful recognition (2 parts x 3 measures, 0 UNCERTAIN). */
  public static final int EXPECTED_MEASURE_COUNT = 6;

  private static final Duration POLL_WAIT = Duration.ofSeconds(1);

  private final JobQueue jobQueue;
  private final StorageFixtures storage;
  private final ObjectMapper objectMapper;
  private final Set<UUID> failFirstAttemptVersions = ConcurrentHashMap.newKeySet();
  private final ConcurrentHashMap<UUID, CopyOnWriteArrayList<ReceivedAttempt>> receivedByVersion =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<UUID, List<UUID>> receivedPartIdsByVersion =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<UUID, Instant> firstFailureSentAt = new ConcurrentHashMap<>();
  private final AtomicBoolean running = new AtomicBoolean(false);
  private volatile Thread thread;

  /** Creates a fake recognition worker backed by {@code jobQueue} and {@code storage}. */
  public FakeWorker(JobQueue jobQueue, StorageFixtures storage, ObjectMapper objectMapper) {
    this.jobQueue = Objects.requireNonNull(jobQueue, "jobQueue");
    this.storage = Objects.requireNonNull(storage, "storage");
    this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
  }

  /** Configures attempt 1 for {@code versionId} to write one file and emit a retryable failure. */
  public void failFirstAttemptFor(UUID versionId) {
    failFirstAttemptVersions.add(Objects.requireNonNull(versionId, "versionId"));
  }

  /** Returns all received attempts for {@code versionId} in receipt order. */
  public List<ReceivedAttempt> receivedAttempts(UUID versionId) {
    CopyOnWriteArrayList<ReceivedAttempt> list = receivedByVersion.get(versionId);
    return list == null ? List.of() : List.copyOf(list);
  }

  /**
   * Returns the {@code scorePartId} list carried by {@code payload.parts[]} in the most recently
   * received request for {@code versionId}, or an empty list if none was received.
   */
  public List<UUID> receivedPartIds(UUID versionId) {
    List<UUID> ids = receivedPartIdsByVersion.get(versionId);
    return ids == null ? List.of() : ids;
  }

  /** Returns the wall-clock instant when the first-attempt {@code FAILED} event was sent. */
  public Instant firstFailureSentAt(UUID versionId) {
    return firstFailureSentAt.get(versionId);
  }

  /** Starts polling the recognition queue on a background daemon thread. */
  public void start() {
    if (!running.compareAndSet(false, true)) {
      return;
    }
    Thread worker = new Thread(this::runLoop, "orchi-fake-recognition-worker");
    worker.setDaemon(true);
    this.thread = worker;
    worker.start();
  }

  @Override
  public void close() {
    if (!running.compareAndSet(true, false)) {
      return;
    }
    Thread worker = this.thread;
    this.thread = null;
    if (worker != null) {
      worker.interrupt();
      try {
        worker.join(5_000L);
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private void runLoop() {
    while (running.get() && !Thread.currentThread().isInterrupted()) {
      try {
        List<QueueMessage> messages = jobQueue.receive(QueueRole.RECOGNITION, 1, POLL_WAIT);
        for (QueueMessage message : messages) {
          handleRequest(message);
        }
      } catch (RuntimeException exception) {
        if (!running.get() || Thread.currentThread().isInterrupted()) {
          break;
        }
      }
    }
  }

  private void handleRequest(QueueMessage message) {
    JsonNode root = objectMapper.readTree(message.body());
    UUID jobId = UUID.fromString(root.get("jobId").asString());
    String jobType = root.get("jobType").asString();
    UUID versionId = UUID.fromString(root.get("versionId").asString());
    int attempt = root.get("attempt").intValue();
    Instant requestedAt = Instant.parse(root.get("requestedAt").asString());

    JsonNode payload = root.get("payload");
    final UUID fileId = UUID.fromString(payload.get("sources").get(0).get("fileId").asString());
    List<RequestPart> requestParts = parseRequestParts(payload.get("parts"));
    JsonNode output = payload.get("output");
    final String outputBucket = output.get("bucket").asString();
    final String outputPrefix = output.get("prefix").asString();

    Instant receivedWallClock = Instant.now();
    receivedByVersion
        .computeIfAbsent(versionId, unused -> new CopyOnWriteArrayList<>())
        .add(new ReceivedAttempt(attempt, receivedWallClock));
    receivedPartIdsByVersion.put(
        versionId, requestParts.stream().map(RequestPart::scorePartId).toList());

    Instant startedAt = requestedAt.plusSeconds(1);

    // 1. Send STARTED.
    sendEvent(baseEvent("STARTED", jobId, jobType, versionId, attempt, startedAt, startedAt));

    // 2. Simulate first-attempt failure when configured for this version.
    if (attempt == 1 && failFirstAttemptVersions.contains(versionId)) {
      storage.put(
          outputPrefix + "score.musicxml",
          NotationJsonFixtures.SAMPLE_MUSIC_XML,
          "application/xml");
      Map<String, Object> error = new LinkedHashMap<>();
      error.put("code", "pipeline_error");
      error.put("retryable", true);
      error.put("message", "simulated first-attempt failure");
      Map<String, Object> failed =
          baseEvent(
              "FAILED", jobId, jobType, versionId, attempt, startedAt, startedAt.plusSeconds(1));
      failed.put("error", error);
      sendEvent(failed);
      firstFailureSentAt.put(versionId, Instant.now());
      jobQueue.delete(QueueRole.RECOGNITION, message.receiptHandle());
      return;
    }

    // 3. Produce notation.json with 0 UNCERTAIN elements mapped to payload.parts[] and upload all
    // 3 artifacts.
    Artifact notation = buildAllRecognized(jobId, versionId, fileId, requestParts);
    NotationJsonFixtures.putAttemptOutputs(storage, outputPrefix, notation);

    // 4. Send SUCCEEDED.
    Map<String, Object> succeeded =
        baseEvent(
            "SUCCEEDED", jobId, jobType, versionId, attempt, startedAt, startedAt.plusSeconds(2));
    succeeded.put("result", notation.toEventResult(outputBucket, outputPrefix));
    sendEvent(succeeded);

    // 5. Delete request message only after SUCCEEDED was published.
    jobQueue.delete(QueueRole.RECOGNITION, message.receiptHandle());
  }

  private void sendEvent(Map<String, Object> event) {
    jobQueue.send(QueueRole.EVENTS, objectMapper.writeValueAsString(event), 0);
  }

  private static Map<String, Object> baseEvent(
      String eventType,
      UUID jobId,
      String jobType,
      UUID versionId,
      int attempt,
      Instant startedAt,
      Instant occurredAt) {
    Map<String, Object> event = new LinkedHashMap<>();
    event.put("schemaVersion", 2);
    event.put("eventId", Ids.next().toString());
    event.put("eventType", eventType);
    event.put("jobId", jobId.toString());
    event.put("jobType", jobType);
    event.put("versionId", versionId.toString());
    event.put("attempt", attempt);
    event.put("workerVersion", WORKER_VERSION);
    event.put("startedAt", startedAt.toString());
    event.put("occurredAt", occurredAt.toString());
    return event;
  }

  private static List<RequestPart> parseRequestParts(JsonNode partsNode) {
    if (partsNode == null || !partsNode.isArray() || partsNode.isEmpty()) {
      throw new IllegalStateException("JobRequest payload.parts must be a non-empty array");
    }
    List<RequestPart> result = new ArrayList<>(partsNode.size());
    for (JsonNode partNode : partsNode) {
      int partIndex = partNode.get("partIndex").intValue();
      UUID scorePartId = UUID.fromString(partNode.get("scorePartId").asString());
      String name =
          partNode.has("name") && !partNode.get("name").isNull()
              ? partNode.get("name").asString()
              : "Part " + (partIndex + 1);
      result.add(new RequestPart(partIndex, scorePartId, name));
    }
    return List.copyOf(result);
  }

  private static Artifact buildAllRecognized(
      UUID jobId, UUID versionId, UUID fileId, List<RequestPart> requestParts) {
    List<PartInput> parts = new ArrayList<>(requestParts.size());
    Map<String, Object> sourcePos = Map.of("fileOrder", 0);
    for (RequestPart requestPart : requestParts) {
      int partIndex = requestPart.partIndex();
      List<MeasureInput> measures = new ArrayList<>(3);
      for (int m = 1; m <= 3; m++) {
        List<ElementInput> elements =
            List.of(
                new ElementInput(
                    "e-" + partIndex + "-" + m + "-1",
                    ElementType.NOTE,
                    0.0,
                    1.0,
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
                        1),
                    sourcePos,
                    RecognitionStatus.RECOGNIZED));
        measures.add(
            new MeasureInput("m-" + partIndex + "-" + m, Integer.toString(m), m, elements));
      }
      parts.add(new PartInput(partIndex, requestPart.scorePartId(), requestPart.name(), measures));
    }
    return NotationJsonFixtures.fromParts(jobId, versionId, fileId, parts);
  }

  private record RequestPart(int partIndex, UUID scorePartId, String name) {}

  /** Record of one request attempt received by {@link FakeWorker}. */
  public record ReceivedAttempt(int attempt, Instant receivedAt) {}
}
