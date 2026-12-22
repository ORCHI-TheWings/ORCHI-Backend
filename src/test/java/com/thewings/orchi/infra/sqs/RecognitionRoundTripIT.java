package com.thewings.orchi.infra.sqs;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.storage.ObjectStore;
import com.thewings.orchi.infra.s3.StorageProperties;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.JobStatus;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.ProcessingJob;
import com.thewings.orchi.jobs.transport.JobQueue;
import com.thewings.orchi.jobs.transport.QueueRole;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.FakeWorker;
import com.thewings.orchi.support.FakeWorker.ReceivedAttempt;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.QueueTestSupport;
import com.thewings.orchi.support.QueueTestSupport.QueueCounts;
import com.thewings.orchi.support.ScoreFixtures;
import com.thewings.orchi.support.StorageFixtures;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-81: full end-to-end recognition flow from file registration through ElasticMQ, {@link
 * FakeWorker}, MinIO result storage, retry with delay, attempt cleanup, and persisted measures.
 */
@TestPropertySource(
    properties = {
      "orchi.ai.enabled=true",
      "orchi.ai.relay-interval=1s",
      "orchi.ai.event-wait=1s",
      "orchi.jobs.retry-delays=1s,2s"
    })
class RecognitionRoundTripIT extends IntegrationTestBase {

  private static final byte[] PNG_SIGNATURE =
      new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

  private static final long MAX_NOTATION_BYTES = 1_048_576L;

  private final HttpClient http = HttpClient.newHttpClient();

  @DynamicPropertySource
  static void registerSqs(DynamicPropertyRegistry registry) {
    QueueTestSupport.registerProperties(registry);
  }

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired ObjectStore objectStore;
  @Autowired S3Client s3Client;
  @Autowired StorageProperties storageProperties;
  @Autowired SqsClient sqsClient;
  @Autowired JobQueue jobQueue;
  @Autowired JobService jobService;

  private AuthFixtures auth;
  private OrgFixtures org;
  private ScoreFixtures scores;
  private StorageFixtures storage;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    storage = new StorageFixtures(s3Client, storageProperties);
    QueueTestSupport.purgeAll(sqsClient);
  }

  /**
   * AT-81 / hardening AT-13: file registration -> outbox relay -> FakeWorker -> event consumer ->
   * measures loaded with {@code scorePartId} matching {@code payload.parts[]}, including retryable
   * attempt-1 failure with delayed retry and failed-attempt prefix cleanup.
   */
  @Test
  void fileRegistrationToRecognizedMeasures() throws Exception {
    Account leader = auth.newAccount("at81-leader");
    UUID groupId = org.createOrchestra(leader, "AT81-" + Ids.next());

    UUID s1 = scores.createScore(leader, groupId, "Score1");
    UUID s1Part1 = scores.createScorePart(leader, s1, "Violin I");
    UUID s1Part2 = scores.createScorePart(leader, s1, "Violin II");
    UUID v1 = createDraft(leader, s1);

    UUID s2 = scores.createScore(leader, groupId, "Score2");
    UUID s2Part1 = scores.createScorePart(leader, s2, "Flute I");
    UUID s2Part2 = scores.createScorePart(leader, s2, "Flute II");
    UUID v2 = createDraft(leader, s2);

    try (FakeWorker worker = new FakeWorker(jobQueue, storage, objectMapper)) {
      worker.start();

      // 1 & 2. V1 succeeds on attempt 1 -> readiness READY and measures match notation.json.
      uploadAndRegisterPng(leader, v1);
      JsonNode v1Ready = awaitReady(leader, v1, Duration.ofSeconds(10));
      assertThat(v1Ready.get("readiness").asString()).isEqualTo("READY");

      ProcessingJob j1 = jobService.latest(JobType.RECOGNITION, v1).orElseThrow();
      assertThat(j1.getStatus()).isEqualTo(JobStatus.SUCCEEDED);
      assertThat(j1.getAttempt()).isEqualTo(1);
      assertThat(j1.getWorkerVersion()).isEqualTo(FakeWorker.WORKER_VERSION);

      List<UUID> v1RequestPartIds = worker.receivedPartIds(v1);
      assertThat(v1RequestPartIds).containsExactly(s1Part1, s1Part2);

      NotationCounts v1Counts = countInStoredNotation(j1.getResultRef());
      assertThat(v1Counts.measures()).isPositive();
      assertThat(v1Counts.elements()).isPositive();
      JsonNode v1Measures = getMeasures(leader, v1);
      assertThat(v1Measures.isArray()).isTrue();
      assertThat(v1Measures).hasSize(v1Counts.measures());
      assertMeasuresMappedToRequestParts(v1Measures, v1RequestPartIds);
      JsonNode v1Elements = getMusicElements(leader, v1);
      assertElementsBelongToMeasures(v1Elements, v1Measures, v1Counts.elements());

      // 3. V2 fails on attempt 1 (retryable) -> retried after >= 1s -> succeeds on attempt 2.
      worker.failFirstAttemptFor(v2);
      uploadAndRegisterPng(leader, v2);
      JsonNode v2Ready = awaitReady(leader, v2, Duration.ofSeconds(10));
      assertThat(v2Ready.get("readiness").asString()).isEqualTo("READY");

      ProcessingJob j2 = jobService.latest(JobType.RECOGNITION, v2).orElseThrow();
      assertThat(j2.getStatus()).isEqualTo(JobStatus.SUCCEEDED);
      assertThat(j2.getAttempt()).isEqualTo(2);
      assertThat(j2.getResultRef()).isEqualTo("recognition/" + v2 + "/" + j2.getId() + "/2/");

      // Failed attempt 1 prefix cleanup runs after commit on the consumer thread; await it.
      awaitPrefixEmpty("recognition/" + v2 + "/" + j2.getId() + "/1/", Duration.ofSeconds(5));

      // FakeWorker received attempts 1 then 2, with attempt 2 >= 1s after first FAILED event.
      List<ReceivedAttempt> v2Attempts = worker.receivedAttempts(v2);
      assertThat(v2Attempts).extracting(ReceivedAttempt::attempt).containsExactly(1, 2);
      Instant firstFailureSent = worker.firstFailureSentAt(v2);
      assertThat(firstFailureSent).isNotNull();
      assertThat(Duration.between(firstFailureSent, v2Attempts.get(1).receivedAt()))
          .isGreaterThanOrEqualTo(Duration.ofSeconds(1));

      List<UUID> v2RequestPartIds = worker.receivedPartIds(v2);
      assertThat(v2RequestPartIds).containsExactly(s2Part1, s2Part2);

      NotationCounts v2Counts = countInStoredNotation(j2.getResultRef());
      assertThat(v2Counts.measures()).isPositive();
      assertThat(v2Counts.elements()).isPositive();
      JsonNode v2Measures = getMeasures(leader, v2);
      assertThat(v2Measures).hasSize(v2Counts.measures());
      assertMeasuresMappedToRequestParts(v2Measures, v2RequestPartIds);
      JsonNode v2Elements = getMusicElements(leader, v2);
      assertElementsBelongToMeasures(v2Elements, v2Measures, v2Counts.elements());
    }

    // All three queues have 0 visible and 0 in-flight messages once processing finishes.
    awaitAllQueuesEmpty(Duration.ofSeconds(5));
  }

  private static void assertMeasuresMappedToRequestParts(
      JsonNode measuresJson, List<UUID> requestPartIds) {
    assertThat(requestPartIds).hasSize(2);
    int part0Count = 0;
    int part1Count = 0;
    for (JsonNode measure : measuresJson) {
      String stableKey = measure.get("stableKey").asString();
      UUID scorePartId = UUID.fromString(measure.get("scorePartId").asString());
      if (stableKey.startsWith("m-0-")) {
        assertThat(scorePartId).isEqualTo(requestPartIds.get(0));
        part0Count++;
      } else {
        assertThat(stableKey).startsWith("m-1-");
        assertThat(scorePartId).isEqualTo(requestPartIds.get(1));
        part1Count++;
      }
    }
    assertThat(part0Count).isEqualTo(3);
    assertThat(part1Count).isEqualTo(3);
  }

  private static void assertElementsBelongToMeasures(
      JsonNode elementsJson, JsonNode measuresJson, int expectedElementCount) {
    assertThat(elementsJson.isArray()).isTrue();
    assertThat(elementsJson).hasSize(expectedElementCount);
    Set<String> loadedMeasureIds = new HashSet<>();
    for (JsonNode measure : measuresJson) {
      loadedMeasureIds.add(measure.get("measureId").asString());
    }
    Set<String> referencedMeasureIds = new HashSet<>();
    for (JsonNode element : elementsJson) {
      String measureId = element.get("measureId").asString();
      assertThat(measureId).isIn(loadedMeasureIds);
      referencedMeasureIds.add(measureId);
    }
    assertThat(referencedMeasureIds).containsExactlyInAnyOrderElementsOf(loadedMeasureIds);
  }

  private NotationCounts countInStoredNotation(String resultPrefix) {
    byte[] bytes = objectStore.read(resultPrefix + "notation.json", MAX_NOTATION_BYTES);
    JsonNode root = objectMapper.readTree(bytes);
    int totalMeasures = 0;
    int totalElements = 0;
    for (JsonNode part : root.get("parts")) {
      JsonNode measuresNode = part.get("measures");
      totalMeasures += measuresNode.size();
      for (JsonNode measure : measuresNode) {
        totalElements += measure.get("elements").size();
      }
    }
    return new NotationCounts(totalMeasures, totalElements);
  }

  private void awaitPrefixEmpty(String prefix, Duration timeout) throws InterruptedException {
    Instant deadline = Instant.now().plus(timeout);
    List<String> remaining = objectStore.listKeys(prefix);
    while (!remaining.isEmpty() && Instant.now().isBefore(deadline)) {
      Thread.sleep(50L);
      remaining = objectStore.listKeys(prefix);
    }
    assertThat(remaining).as("objects remaining under %s", prefix).isEmpty();
  }

  private UUID createDraft(Account leader, UUID scoreId) throws Exception {
    String response =
        mvc.perform(
                post("/api/v1/scores/" + scoreId + "/score-versions")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return UUID.fromString(objectMapper.readTree(response).get("versionId").asString());
  }

  private void uploadAndRegisterPng(Account leader, UUID versionId) throws Exception {
    String uploadResponse =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/score-files/upload-urls")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                            + "\"byteSize\":1000,\"fileOrder\":0}]"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode item = objectMapper.readTree(uploadResponse).get(0);
    URI uploadUrl = URI.create(item.get("uploadUrl").asString());
    String objectKey = item.get("objectKey").asString();

    HttpRequest put =
        HttpRequest.newBuilder(uploadUrl)
            .header("Content-Type", "image/png")
            .PUT(HttpRequest.BodyPublishers.ofByteArray(pngBytes(1000)))
            .build();
    HttpResponse<Void> putResponse = http.send(put, HttpResponse.BodyHandlers.discarding());
    assertThat(putResponse.statusCode()).isBetween(200, 299);

    mvc.perform(
            post("/api/v1/score-versions/" + versionId + "/score-files")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "[{\"objectKey\":\""
                        + objectKey
                        + "\",\"fileType\":\"IMAGE\",\"fileOrder\":0}]"))
        .andExpect(status().isCreated());
  }

  private JsonNode awaitReady(Account leader, UUID versionId, Duration timeout) throws Exception {
    Instant deadline = Instant.now().plus(timeout);
    JsonNode latest = null;
    while (Instant.now().isBefore(deadline)) {
      String body =
          mvc.perform(get("/api/v1/score-versions/" + versionId).with(bearer(leader.accessToken())))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();
      latest = objectMapper.readTree(body);
      if ("READY".equals(latest.get("readiness").asString())) {
        return latest;
      }
      Thread.sleep(100L);
    }
    throw new AssertionError(
        "Version " + versionId + " did not become READY within " + timeout + "; last=" + latest);
  }

  private JsonNode getMeasures(Account leader, UUID versionId) throws Exception {
    String body =
        mvc.perform(
                get("/api/v1/score-versions/" + versionId + "/measures")
                    .with(bearer(leader.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return objectMapper.readTree(body);
  }

  private JsonNode getMusicElements(Account leader, UUID versionId) throws Exception {
    String body =
        mvc.perform(
                get("/api/v1/score-versions/" + versionId + "/music-elements")
                    .with(bearer(leader.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return objectMapper.readTree(body);
  }

  private record NotationCounts(int measures, int elements) {}

  private void awaitAllQueuesEmpty(Duration timeout) throws InterruptedException {
    Instant deadline = Instant.now().plus(timeout);
    while (true) {
      boolean allEmpty = true;
      for (QueueRole role : QueueRole.values()) {
        QueueCounts counts = QueueTestSupport.counts(sqsClient, role);
        if (counts.visible() != 0 || counts.notVisible() != 0) {
          allEmpty = false;
          break;
        }
      }
      if (allEmpty || !Instant.now().isBefore(deadline)) {
        break;
      }
      Thread.sleep(100L);
    }
    for (QueueRole role : QueueRole.values()) {
      QueueCounts counts = QueueTestSupport.counts(sqsClient, role);
      assertThat(counts.visible()).as("visible messages on %s", role).isZero();
      assertThat(counts.notVisible()).as("in-flight messages on %s", role).isZero();
    }
  }

  private static byte[] pngBytes(int length) {
    byte[] bytes = new byte[length];
    System.arraycopy(PNG_SIGNATURE, 0, bytes, 0, PNG_SIGNATURE.length);
    Arrays.fill(bytes, PNG_SIGNATURE.length, length, (byte) 0x2A);
    return bytes;
  }
}
