package com.thewings.orci.score.job;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.infra.s3.StorageProperties;
import com.thewings.orci.jobs.JobOutcome;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.jobs.ProcessingJobRepository;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.JobFixtures;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.ScoreFixtures;
import com.thewings.orci.support.StorageFixtures;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Integration tests for the processing jobs API ({@code
 * /score-versions/{versionId}/processing-jobs} and {@code /processing-jobs/{jobId}}, scenarios
 * AT-52 through AT-56).
 */
class ProcessingJobIT extends IntegrationTestBase {

  private static final MediaType PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON;

  private final HttpClient http = HttpClient.newHttpClient();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired JobService jobService;
  @Autowired ProcessingJobRepository processingJobs;
  @Autowired JdbcTemplate jdbc;
  @Autowired S3Client s3Client;
  @Autowired StorageProperties storageProperties;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;
  StorageFixtures storage;
  JobFixtures jobFixtures;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    storage = new StorageFixtures(s3Client, storageProperties);
    jobFixtures = new JobFixtures(jobService, storage);
  }

  /** AT-52: PDF_EXPORT job is created once per version and reused sequentially and concurrently. */
  @Test
  void pdfJobIsCreatedOnceAndReused() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member1 = auth.newAccount("member1");
    Account member2 = auth.newAccount("member2");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, part, member1.userId());
    org.addMember(leader, part, member2.userId());

    UUID scoreA = scores.createScore(leader, part, "SA");
    UUID va = versions.createAndPublishFirst(leader, scoreA);
    UUID scoreB = scores.createScore(leader, part, "SB");
    final UUID vb = versions.createAndPublishFirst(leader, scoreB);

    // 1. M1 requests PDF_EXPORT on VA -> 201 QUEUED, requestedBy = M1, Location header.
    ResultActions first =
        mvc.perform(
                post("/api/v1/score-versions/" + va + "/processing-jobs")
                    .with(bearer(member1.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"jobType\":\"PDF_EXPORT\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.jobType").value("PDF_EXPORT"))
            .andExpect(jsonPath("$.versionId").value(va.toString()))
            .andExpect(jsonPath("$.status").value("QUEUED"))
            .andExpect(jsonPath("$.attempt").value(0))
            .andExpect(jsonPath("$.requestedBy").value(member1.userId().toString()))
            .andExpect(jsonPath("$.requestedAt").value(NOW.toString()))
            .andExpect(jsonPath("$.startedAt").value(nullValue()))
            .andExpect(jsonPath("$.finishedAt").value(nullValue()))
            .andExpect(jsonPath("$.resultRef").value(nullValue()))
            .andExpect(jsonPath("$.errorCode").value(nullValue()))
            .andExpect(jsonPath("$.workerVersion").value("unassigned"))
            .andExpect(jsonPath("$.downloadUrl").value(nullValue()))
            .andExpect(jsonPath("$.downloadUrlExpiresAt").value(nullValue()));
    UUID vaJobId = UUID.fromString(body(first).get("jobId").asString());
    first.andExpect(header().string("Location", "/api/v1/processing-jobs/" + vaJobId));

    // 2. M2 repeats the same request on VA -> 200 with the same jobId, no Location header.
    mvc.perform(
            post("/api/v1/score-versions/" + va + "/processing-jobs")
                .with(bearer(member2.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"PDF_EXPORT\"}"))
        .andExpect(status().isOk())
        .andExpect(header().doesNotExist("Location"))
        .andExpect(jsonPath("$.jobId").value(vaJobId.toString()))
        .andExpect(jsonPath("$.jobType").value("PDF_EXPORT"))
        .andExpect(jsonPath("$.versionId").value(va.toString()))
        .andExpect(jsonPath("$.status").value("QUEUED"))
        .andExpect(jsonPath("$.requestedBy").value(member1.userId().toString()))
        .andExpect(jsonPath("$.downloadUrl").value(nullValue()))
        .andExpect(jsonPath("$.downloadUrlExpiresAt").value(nullValue()));

    List<ProcessingJob> vaPdfJobs = jobsOfType(va, JobType.PDF_EXPORT);
    assertThat(vaPdfJobs).hasSize(1);
    assertThat(vaPdfJobs.get(0).getId()).isEqualTo(vaJobId);

    // 3. Two concurrent PDF_EXPORT requests on VB behind a latch -> one 201 and one 200, 1 row.
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<MockHttpServletResponse> f1 =
          pool.submit(() -> postPdfAfterLatch(member1, vb, ready, go));
      Future<MockHttpServletResponse> f2 =
          pool.submit(() -> postPdfAfterLatch(member2, vb, ready, go));
      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      go.countDown();

      MockHttpServletResponse r1 = f1.get(15, TimeUnit.SECONDS);
      MockHttpServletResponse r2 = f2.get(15, TimeUnit.SECONDS);
      List<MockHttpServletResponse> responses = List.of(r1, r2);
      assertThat(responses)
          .extracting(MockHttpServletResponse::getStatus)
          .containsExactlyInAnyOrder(201, 200);

      JsonNode body1 = objectMapper.readTree(r1.getContentAsString(StandardCharsets.UTF_8));
      JsonNode body2 = objectMapper.readTree(r2.getContentAsString(StandardCharsets.UTF_8));
      UUID vbJobId = UUID.fromString(body1.get("jobId").asString());
      assertThat(UUID.fromString(body2.get("jobId").asString())).isEqualTo(vbJobId);
      assertThat(body1.get("status").asString()).isEqualTo("QUEUED");
      assertThat(body2.get("status").asString()).isEqualTo("QUEUED");

      MockHttpServletResponse createdResp =
          responses.stream().filter(r -> r.getStatus() == 201).findFirst().orElseThrow();
      MockHttpServletResponse reusedResp =
          responses.stream().filter(r -> r.getStatus() == 200).findFirst().orElseThrow();
      assertThat(createdResp.getHeader("Location")).isEqualTo("/api/v1/processing-jobs/" + vbJobId);
      assertThat(reusedResp.getHeader("Location")).isNull();

      List<ProcessingJob> vbPdfJobs = jobsOfType(vb, JobType.PDF_EXPORT);
      assertThat(vbPdfJobs).hasSize(1);
      assertThat(vbPdfJobs.get(0).getId()).isEqualTo(vbJobId);
    } finally {
      pool.shutdownNow();
    }
  }

  /** AT-53: only PDF_EXPORT can be requested; RECOGNITION, ACCOMPANIMENT and unknown values 400. */
  @Test
  void onlyPdfExportCanBeRequested() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, part, member.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID va = versions.createAndPublishFirst(leader, scoreId);

    List<JobSnapshot> beforeVersionJobs = snapshotJobs(va);
    long beforeTotalCount = processingJobs.count();

    mvc.perform(
            post("/api/v1/score-versions/" + va + "/processing-jobs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"RECOGNITION\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("jobType"));

    mvc.perform(
            post("/api/v1/score-versions/" + va + "/processing-jobs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"ACCOMPANIMENT\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("jobType"));

    mvc.perform(
            post("/api/v1/score-versions/" + va + "/processing-jobs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"X\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON));

    mvc.perform(
            post("/api/v1/score-versions/" + va + "/processing-jobs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("jobType"));

    assertThat(snapshotJobs(va)).isEqualTo(beforeVersionJobs);
    assertThat(processingJobs.count()).isEqualTo(beforeTotalCount);
  }

  /**
   * AT-54: succeeded PDF job returns a working presigned download URL and is reused until its
   * resultRef is cleared, after which a new QUEUED job is created.
   */
  @Test
  void succeededPdfHasDownloadUrlAndClearedResultMakesNewJob() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, part, member.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID va = versions.createAndPublishFirst(leader, scoreId);

    UUID jobId =
        UUID.fromString(
            body(mvc.perform(
                        post("/api/v1/score-versions/" + va + "/processing-jobs")
                            .with(bearer(member.accessToken()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"jobType\":\"PDF_EXPORT\"}"))
                    .andExpect(status().isCreated()))
                .get("jobId")
                .asString());

    byte[] pdfBytes = pdfBytes(200);
    jobFixtures.succeedPdf(jobId, "exports/va.pdf", pdfBytes);

    // 1. GET returns SUCCEEDED with resultRef, downloadUrl & downloadUrlExpiresAt; HTTP GET returns
    // the exact 200 bytes.
    JsonNode fetched =
        body(
            mvc.perform(get("/api/v1/processing-jobs/" + jobId).with(bearer(member.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.jobType").value("PDF_EXPORT"))
                .andExpect(jsonPath("$.versionId").value(va.toString()))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.resultRef").value("exports/va.pdf"))
                .andExpect(jsonPath("$.workerVersion").value(JobFixtures.FIXTURE_WORKER_VERSION))
                .andExpect(jsonPath("$.finishedAt").isString())
                .andExpect(jsonPath("$.errorCode").value(nullValue()))
                .andExpect(jsonPath("$.downloadUrl").isString())
                .andExpect(jsonPath("$.downloadUrlExpiresAt").isString()));

    Instant expiresAt = Instant.parse(fetched.get("downloadUrlExpiresAt").asString());
    assertThat(expiresAt).isAfter(Instant.now().minusSeconds(5));

    URI downloadUrl = URI.create(fetched.get("downloadUrl").asString());
    HttpResponse<byte[]> downloaded =
        http.send(
            HttpRequest.newBuilder(downloadUrl).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray());
    assertThat(downloaded.statusCode()).isEqualTo(200);
    assertThat(downloaded.body()).hasSize(200).isEqualTo(pdfBytes);

    // 2. POST again reuses J with 200 and still includes the download URL.
    mvc.perform(
            post("/api/v1/score-versions/" + va + "/processing-jobs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"PDF_EXPORT\"}"))
        .andExpect(status().isOk())
        .andExpect(header().doesNotExist("Location"))
        .andExpect(jsonPath("$.jobId").value(jobId.toString()))
        .andExpect(jsonPath("$.status").value("SUCCEEDED"))
        .andExpect(jsonPath("$.resultRef").value("exports/va.pdf"))
        .andExpect(jsonPath("$.downloadUrl").isString())
        .andExpect(jsonPath("$.downloadUrlExpiresAt").isString());
    assertThat(jobsOfType(va, JobType.PDF_EXPORT)).hasSize(1);

    // 3. Simulate retention clearing result_ref -> GET drops downloadUrl, POST creates a new 201.
    int updated =
        jdbc.update("UPDATE processing_job SET result_ref = NULL WHERE job_id = ?", jobId);
    assertThat(updated).isEqualTo(1);

    mvc.perform(get("/api/v1/processing-jobs/" + jobId).with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SUCCEEDED"))
        .andExpect(jsonPath("$.resultRef").value(nullValue()))
        .andExpect(jsonPath("$.downloadUrl").value(nullValue()))
        .andExpect(jsonPath("$.downloadUrlExpiresAt").value(nullValue()));

    ResultActions recreated =
        mvc.perform(
                post("/api/v1/score-versions/" + va + "/processing-jobs")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"jobType\":\"PDF_EXPORT\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.jobType").value("PDF_EXPORT"))
            .andExpect(jsonPath("$.versionId").value(va.toString()))
            .andExpect(jsonPath("$.status").value("QUEUED"))
            .andExpect(jsonPath("$.attempt").value(0))
            .andExpect(jsonPath("$.requestedBy").value(member.userId().toString()))
            .andExpect(jsonPath("$.workerVersion").value("unassigned"))
            .andExpect(jsonPath("$.resultRef").value(nullValue()))
            .andExpect(jsonPath("$.downloadUrl").value(nullValue()))
            .andExpect(jsonPath("$.downloadUrlExpiresAt").value(nullValue()));
    UUID newJobId = UUID.fromString(body(recreated).get("jobId").asString());
    assertThat(newJobId).isNotEqualTo(jobId);
    recreated.andExpect(header().string("Location", "/api/v1/processing-jobs/" + newJobId));
    assertThat(jobsOfType(va, JobType.PDF_EXPORT)).hasSize(2);
  }

  /** AT-55: job list, creation and get visibility follow VERSION_VIEWER(v) (404 outside view). */
  @Test
  void jobVisibilityFollowsVersionViewer() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");
    Account outsider = auth.newAccount("outsider");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, part, member.userId());
    org.createOrchestra(outsider, "O");

    UUID scoreId = scores.createScore(leader, part, "S");
    UUID va = versions.createFirstDraft(leader, scoreId);
    versions.publish(leader, va);
    UUID vaRecognitionJobId = jobService.submit(JobType.RECOGNITION, va, null).getId();

    UUID draftScoreId = scores.createScore(leader, part, "S-draft");
    UUID vd = versions.createFirstDraft(leader, draftScoreId);
    UUID vdRecognitionJobId = jobService.submit(JobType.RECOGNITION, vd, null).getId();

    // 1. M lists jobs of active VA -> 200, includes VA's RECOGNITION job.
    JsonNode vaList =
        body(
            mvc.perform(
                    get("/api/v1/score-versions/" + va + "/processing-jobs")
                        .with(bearer(member.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2)));
    List<String> vaJobIds = new ArrayList<>();
    vaList.get("content").forEach(item -> vaJobIds.add(item.get("jobId").asString()));
    assertThat(vaJobIds).contains(vaRecognitionJobId.toString());

    // 2. M lists jobs of draft VD -> 404.
    mvc.perform(
            get("/api/v1/score-versions/" + vd + "/processing-jobs")
                .with(bearer(member.accessToken())))
        .andExpect(status().isNotFound());

    // 3. M gets job on draft VD -> 404.
    mvc.perform(
            get("/api/v1/processing-jobs/" + vdRecognitionJobId).with(bearer(member.accessToken())))
        .andExpect(status().isNotFound());

    // 4. Outsider O gets job on active VA -> 404.
    mvc.perform(
            get("/api/v1/processing-jobs/" + vaRecognitionJobId)
                .with(bearer(outsider.accessToken())))
        .andExpect(status().isNotFound());

    // Outsider cannot list or create on VA; member cannot create on draft VD.
    mvc.perform(
            get("/api/v1/score-versions/" + va + "/processing-jobs")
                .with(bearer(outsider.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(
            post("/api/v1/score-versions/" + va + "/processing-jobs")
                .with(bearer(outsider.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"PDF_EXPORT\"}"))
        .andExpect(status().isNotFound());
    List<JobSnapshot> vdJobsBefore = snapshotJobs(vd);
    mvc.perform(
            post("/api/v1/score-versions/" + vd + "/processing-jobs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"PDF_EXPORT\"}"))
        .andExpect(status().isNotFound());
    assertThat(snapshotJobs(vd)).isEqualTo(vdJobsBefore);

    // Manager L can see draft VD's jobs.
    mvc.perform(
            get("/api/v1/score-versions/" + vd + "/processing-jobs")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page.totalElements").value(1))
        .andExpect(jsonPath("$.content[0].jobId").value(vdRecognitionJobId.toString()));
    mvc.perform(
            get("/api/v1/processing-jobs/" + vdRecognitionJobId).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jobId").value(vdRecognitionJobId.toString()));
  }

  /** AT-56: job list is paginated and single-job GET returns unassigned attempt 0 with no URL. */
  @Test
  void jobListIsPaged() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");

    UUID va = versions.createFirstDraft(leader, scoreId);
    versions.publish(leader, va); // automatically queues ACCOMPANIMENT
    final UUID recognitionJobId = jobService.submit(JobType.RECOGNITION, va, null).getId();
    UUID pdfJobId =
        UUID.fromString(
            body(mvc.perform(
                        post("/api/v1/score-versions/" + va + "/processing-jobs")
                            .with(bearer(leader.accessToken()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"jobType\":\"PDF_EXPORT\"}"))
                    .andExpect(status().isCreated()))
                .get("jobId")
                .asString());

    JsonNode page0 =
        body(
            mvc.perform(
                    get("/api/v1/score-versions/" + va + "/processing-jobs")
                        .param("page", "0")
                        .param("size", "2")
                        .with(bearer(leader.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.page.number").value(0))
                .andExpect(jsonPath("$.page.size").value(2))
                .andExpect(jsonPath("$.page.totalElements").value(3))
                .andExpect(jsonPath("$.page.totalPages").value(2)));

    JsonNode page1 =
        body(
            mvc.perform(
                    get("/api/v1/score-versions/" + va + "/processing-jobs")
                        .param("page", "1")
                        .param("size", "2")
                        .with(bearer(leader.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.page.number").value(1))
                .andExpect(jsonPath("$.page.size").value(2))
                .andExpect(jsonPath("$.page.totalElements").value(3))
                .andExpect(jsonPath("$.page.totalPages").value(2)));

    List<String> allIds = new ArrayList<>();
    List<String> allTypes = new ArrayList<>();
    page0
        .get("content")
        .forEach(
            item -> {
              allIds.add(item.get("jobId").asString());
              allTypes.add(item.get("jobType").asString());
            });
    page1
        .get("content")
        .forEach(
            item -> {
              allIds.add(item.get("jobId").asString());
              allTypes.add(item.get("jobType").asString());
            });
    assertThat(allIds).hasSize(3).doesNotHaveDuplicates();
    assertThat(allIds).contains(recognitionJobId.toString(), pdfJobId.toString());
    assertThat(allTypes).containsExactlyInAnyOrder("RECOGNITION", "ACCOMPANIMENT", "PDF_EXPORT");

    mvc.perform(
            get("/api/v1/processing-jobs/" + recognitionJobId).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jobId").value(recognitionJobId.toString()))
        .andExpect(jsonPath("$.jobType").value("RECOGNITION"))
        .andExpect(jsonPath("$.versionId").value(va.toString()))
        .andExpect(jsonPath("$.status").value("QUEUED"))
        .andExpect(jsonPath("$.attempt").value(0))
        .andExpect(jsonPath("$.requestedBy").value(nullValue()))
        .andExpect(jsonPath("$.requestedAt").value(NOW.toString()))
        .andExpect(jsonPath("$.startedAt").value(nullValue()))
        .andExpect(jsonPath("$.finishedAt").value(nullValue()))
        .andExpect(jsonPath("$.resultRef").value(nullValue()))
        .andExpect(jsonPath("$.errorCode").value(nullValue()))
        .andExpect(jsonPath("$.workerVersion").value("unassigned"))
        .andExpect(jsonPath("$.downloadUrl").value(nullValue()))
        .andExpect(jsonPath("$.downloadUrlExpiresAt").value(nullValue()));
  }

  /**
   * RUNNING PDF job is reused, FAILED PDF job creates a fresh job, and non-PDF succeeded jobs never
   * expose a downloadUrl.
   */
  @Test
  void runningReusedFailedCreatesNewAndNonPdfHasNoDownloadUrl() throws Exception {
    Account leader = auth.newAccount("leader");
    UUID group = org.createOrchestra(leader, "G");
    UUID scoreId = scores.createScore(leader, group, "S");
    UUID va = versions.createAndPublishFirst(leader, scoreId);

    // 1. Create PDF job, move to RUNNING -> POST reuses it (200).
    UUID firstPdfId =
        UUID.fromString(
            body(mvc.perform(
                        post("/api/v1/score-versions/" + va + "/processing-jobs")
                            .with(bearer(leader.accessToken()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"jobType\":\"PDF_EXPORT\"}"))
                    .andExpect(status().isCreated()))
                .get("jobId")
                .asString());
    jobService.markRunning(firstPdfId, NOW.plusSeconds(1));

    mvc.perform(
            post("/api/v1/score-versions/" + va + "/processing-jobs")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"PDF_EXPORT\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jobId").value(firstPdfId.toString()))
        .andExpect(jsonPath("$.status").value("RUNNING"))
        .andExpect(jsonPath("$.attempt").value(1))
        .andExpect(jsonPath("$.downloadUrl").value(nullValue()))
        .andExpect(jsonPath("$.downloadUrlExpiresAt").value(nullValue()));

    // 2. Fail the PDF job -> POST creates a new 201 QUEUED job.
    jobService.fail(firstPdfId, "render_error");
    mvc.perform(get("/api/v1/processing-jobs/" + firstPdfId).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("FAILED"))
        .andExpect(jsonPath("$.errorCode").value("render_error"))
        .andExpect(jsonPath("$.downloadUrl").value(nullValue()));

    UUID secondPdfId =
        UUID.fromString(
            body(mvc.perform(
                        post("/api/v1/score-versions/" + va + "/processing-jobs")
                            .with(bearer(leader.accessToken()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"jobType\":\"PDF_EXPORT\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("QUEUED")))
                .get("jobId")
                .asString());
    assertThat(secondPdfId).isNotEqualTo(firstPdfId);

    // 3. Succeeded ACCOMPANIMENT job with resultRef still has downloadUrl == null.
    UUID accompanimentJobId = jobsOfType(va, JobType.ACCOMPANIMENT).get(0).getId();
    jobService.succeed(
        accompanimentJobId, new JobOutcome("accompaniment/va/part.midi", "worker/1.0", Map.of()));
    mvc.perform(
            get("/api/v1/processing-jobs/" + accompanimentJobId).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("SUCCEEDED"))
        .andExpect(jsonPath("$.resultRef").value("accompaniment/va/part.midi"))
        .andExpect(jsonPath("$.downloadUrl").value(nullValue()))
        .andExpect(jsonPath("$.downloadUrlExpiresAt").value(nullValue()));
  }

  /** Unknown version/job IDs return 404; invalid page parameters return 400 with errors[]. */
  @Test
  void unknownResourcesAndInvalidPagingReturnExpectedStatuses() throws Exception {
    Account leader = auth.newAccount("leader");
    UUID group = org.createOrchestra(leader, "G");
    UUID scoreId = scores.createScore(leader, group, "S");
    UUID va = versions.createAndPublishFirst(leader, scoreId);

    UUID missingVersion = Ids.next();
    UUID missingJob = Ids.next();

    mvc.perform(
            get("/api/v1/score-versions/" + missingVersion + "/processing-jobs")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(
            post("/api/v1/score-versions/" + missingVersion + "/processing-jobs")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"PDF_EXPORT\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/processing-jobs/" + missingJob).with(bearer(leader.accessToken())))
        .andExpect(status().isNotFound());

    mvc.perform(
            get("/api/v1/score-versions/" + va + "/processing-jobs")
                .param("page", "-1")
                .param("size", "0")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
        .andExpect(jsonPath("$.errors").isArray());
  }

  private MockHttpServletResponse postPdfAfterLatch(
      Account caller, UUID versionId, CountDownLatch ready, CountDownLatch go) throws Exception {
    ready.countDown();
    go.await(5, TimeUnit.SECONDS);
    return mvc.perform(
            post("/api/v1/score-versions/" + versionId + "/processing-jobs")
                .with(bearer(caller.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"jobType\":\"PDF_EXPORT\"}"))
        .andReturn()
        .getResponse();
  }

  private List<ProcessingJob> jobsOfType(UUID versionId, JobType type) {
    return jobService.list(versionId, PageRequest.of(0, 50)).getContent().stream()
        .filter(job -> job.getJobType() == type)
        .toList();
  }

  private List<JobSnapshot> snapshotJobs(UUID versionId) {
    return jobService.list(versionId, PageRequest.of(0, 50)).getContent().stream()
        .sorted(Comparator.comparing(ProcessingJob::getId))
        .map(JobSnapshot::of)
        .toList();
  }

  private JsonNode body(ResultActions result) throws Exception {
    return objectMapper.readTree(
        result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  private static byte[] pdfBytes(int length) {
    byte[] header = "%PDF-1.4\n".getBytes(StandardCharsets.US_ASCII);
    byte[] bytes = new byte[length];
    System.arraycopy(header, 0, bytes, 0, header.length);
    Arrays.fill(bytes, header.length, length, (byte) '0');
    return bytes;
  }

  private record JobSnapshot(
      UUID id,
      JobType type,
      UUID versionId,
      JobStatus status,
      int attempt,
      UUID requestedBy,
      Instant requestedAt,
      Instant startedAt,
      Instant finishedAt,
      String resultRef,
      String errorCode,
      String workerVersion) {

    static JobSnapshot of(ProcessingJob job) {
      return new JobSnapshot(
          job.getId(),
          job.getJobType(),
          job.getVersionId(),
          job.getStatus(),
          job.getAttempt(),
          job.getRequestedBy(),
          job.getRequestedAt(),
          job.getStartedAt(),
          job.getFinishedAt(),
          job.getResultRef(),
          job.getErrorCode(),
          job.getWorkerVersion());
    }
  }
}
