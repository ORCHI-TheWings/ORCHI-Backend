package com.thewings.orchi.infra.sqs;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.JobStatus;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.ProcessingJob;
import com.thewings.orchi.jobs.transport.JobEventConsumer;
import com.thewings.orchi.jobs.transport.JobQueue;
import com.thewings.orchi.jobs.transport.OutboxRelay;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-82: with {@code orchi.ai.enabled=false}, the application runs without any queue container or
 * background AI schedulers and leaves submitted recognition outbox rows unpublished.
 */
@TestPropertySource(
    properties = {"orchi.ai.enabled=false", "orchi.ai.sqs.endpoint=http://localhost:1"})
class AiDisabledIT extends IntegrationTestBase {

  private static final byte[] PNG_SIGNATURE =
      new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

  private final HttpClient http = HttpClient.newHttpClient();

  @Autowired ApplicationContext context;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired JobService jobService;

  private AuthFixtures auth;
  private OrgFixtures org;
  private ScoreFixtures scores;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
  }

  /**
   * AT-82: context starts cleanly without ElasticMQ, health is UP, AI transport/schedule beans are
   * absent, and file registration queues a recognition job with an unpublished outbox row.
   */
  @Test
  void appRunsWithoutQueueAndKeepsOutbox() throws Exception {
    mvc.perform(get("/actuator/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));

    assertThat(context.getBeansOfType(AiOutboxRelayScheduler.class)).isEmpty();
    assertThat(context.getBeansOfType(AiEventConsumerRunner.class)).isEmpty();
    assertThat(context.getBeansOfType(AiJobWatchdogScheduler.class)).isEmpty();
    assertThat(context.getBeansOfType(OutboxRelay.class)).isEmpty();
    assertThat(context.getBeansOfType(JobEventConsumer.class)).isEmpty();
    assertThat(context.getBeansOfType(JobQueue.class)).isEmpty();
    assertThat(context.getBeansOfType(SqsClient.class)).isEmpty();

    Account leader = auth.newAccount("at82-leader");
    UUID groupId = org.createOrchestra(leader, "AT82-" + Ids.next());
    UUID scoreId = scores.createScore(leader, groupId, "Score");
    String draftBody =
        mvc.perform(
                post("/api/v1/scores/" + scoreId + "/score-versions")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    UUID versionId = UUID.fromString(objectMapper.readTree(draftBody).get("versionId").asString());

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

    ProcessingJob job = jobService.latest(JobType.RECOGNITION, versionId).orElseThrow();
    assertThat(job.getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(job.getAttempt()).isZero();

    List<Map<String, Object>> outbox =
        jdbc.queryForList(
            "SELECT outbox_id, attempt, published_at FROM job_outbox WHERE job_id = ?",
            job.getId());
    assertThat(outbox).hasSize(1);
    assertThat(outbox.get(0).get("attempt")).isEqualTo(1);
    assertThat(outbox.get(0).get("published_at")).isNull();
  }

  private static byte[] pngBytes(int length) {
    byte[] bytes = new byte[length];
    System.arraycopy(PNG_SIGNATURE, 0, bytes, 0, PNG_SIGNATURE.length);
    Arrays.fill(bytes, PNG_SIGNATURE.length, length, (byte) 0x2A);
    return bytes;
  }
}
