package com.thewings.orci.score.file;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.storage.ObjectStore;
import com.thewings.orci.infra.s3.StorageProperties;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.score.ScoreFileRepository;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.ScoreFixtures;
import com.thewings.orci.support.StorageFixtures;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-37: file registration verifies uploads, copies to immutable keys and queues one recognition
 * job.
 */
class FileRegistrationIT extends IntegrationTestBase {

  private static final byte[] PNG_SIGNATURE =
      new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

  private final HttpClient http = HttpClient.newHttpClient();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired ObjectStore objectStore;
  @Autowired S3Client s3Client;
  @Autowired StorageProperties storageProperties;
  @Autowired ScoreFileRepository scoreFiles;
  @Autowired JobService jobService;
  @Autowired JdbcTemplate jdbc;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;
  StorageFixtures storage;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    storage = new StorageFixtures(s3Client, storageProperties);
  }

  /**
   * AT-37: full upload, verification, copy, delete temp key, single recognition job, and download.
   */
  @Test
  void registrationVerifiesCopiesAndQueuesRecognitionOnce() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID versionId = versions.createFirstDraft(leader, scoreId);

    // Prepare derived draft VD on a separate score so we can test 409 DERIVED_VERSION.
    UUID scoreDerived = scores.createScore(leader, part, "SD");
    UUID activeBase = versions.createAndPublishFirst(leader, scoreDerived);
    final UUID derivedDraft = insertDerivedDraft(leader, scoreDerived, activeBase);

    // Issue upload URL for V (PNG, 1000 bytes, order 0).
    JsonNode issued =
        body(mvc.perform(
                    post("/api/v1/score-versions/" + versionId + "/score-files/upload-urls")
                        .with(bearer(leader.accessToken()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                                + "\"byteSize\":1000,\"fileOrder\":0}]"))
                .andExpect(status().isOk()))
            .get(0);
    final URI uploadUrl = URI.create(issued.get("uploadUrl").asString());
    String objectKey = issued.get("objectKey").asString();

    // 1. Key from another version -> 400 UNKNOWN_UPLOAD.
    String wrongVersionKey = "uploads/" + Ids.next() + "/" + leader.userId() + "/x_0_1000.png";
    register(leader, versionId, wrongVersionKey)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("UNKNOWN_UPLOAD"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/unknown-upload"));
    assertThat(scoreFiles.findByVersionIdOrderByFileOrderAsc(versionId)).isEmpty();
    assertThat(jobService.list(versionId, PageRequest.of(0, 10)).getContent()).isEmpty();

    // 2. Object not uploaded yet -> 400 UPLOAD_MISMATCH.
    register(leader, versionId, objectKey)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("UPLOAD_MISMATCH"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/upload-mismatch"));

    // 3. Object uploaded with wrong size (900 != 1000) -> 400 UPLOAD_MISMATCH.
    storage.put(objectKey, pngBytes(900), "image/png");
    register(leader, versionId, objectKey)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("UPLOAD_MISMATCH"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/upload-mismatch"));
    assertThat(scoreFiles.findByVersionIdOrderByFileOrderAsc(versionId)).isEmpty();
    assertThat(jobService.list(versionId, PageRequest.of(0, 10)).getContent()).isEmpty();

    // 4. Delete K, HTTP PUT valid 1000-byte PNG to uploadUrl, then register -> 201 + copy + delete
    // K.
    objectStore.delete(objectKey);
    byte[] payload = pngBytes(1000);
    HttpResponse<Void> putResponse =
        http.send(
            HttpRequest.newBuilder(uploadUrl)
                .header("Content-Type", "image/png")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build(),
            HttpResponse.BodyHandlers.discarding());
    assertThat(putResponse.statusCode()).isEqualTo(200);

    String expectedFinalKey = "scores/" + scoreId + "/versions/" + versionId + "/files/0.png";
    JsonNode registered =
        body(
            register(leader, versionId, objectKey)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].versionId").value(versionId.toString()))
                .andExpect(jsonPath("$[0].fileUri").value(expectedFinalKey))
                .andExpect(jsonPath("$[0].fileType").value("IMAGE"))
                .andExpect(jsonPath("$[0].fileOrder").value(0))
                .andExpect(jsonPath("$[0].downloadUrl").isString())
                .andExpect(jsonPath("$[0].downloadUrlExpiresAt").isString()));
    UUID fileId = UUID.fromString(registered.get(0).get("fileId").asString());

    assertThat(objectStore.head(expectedFinalKey)).isPresent();
    assertThat(objectStore.head(objectKey)).isEmpty();

    List<ProcessingJob> jobs = jobService.list(versionId, PageRequest.of(0, 10)).getContent();
    assertThat(jobs).hasSize(1);
    assertThat(jobs.get(0).getJobType()).isEqualTo(JobType.RECOGNITION);
    assertThat(jobs.get(0).getStatus()).isEqualTo(JobStatus.QUEUED);
    assertThat(jobs.get(0).getRequestedBy()).isNull();

    // 5. Repeat registration -> 409 FILES_ALREADY_REGISTERED, job count stays 1.
    register(leader, versionId, objectKey)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("FILES_ALREADY_REGISTERED"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/files-already-registered"));
    assertThat(jobService.list(versionId, PageRequest.of(0, 10)).getContent()).hasSize(1);
    assertThat(scoreFiles.findByVersionIdOrderByFileOrderAsc(versionId)).hasSize(1);

    // 6. Registration on derived version VD -> 409 DERIVED_VERSION.
    register(leader, derivedDraft, objectKey)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DERIVED_VERSION"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/derived-version"));
    assertThat(jobService.list(derivedDraft, PageRequest.of(0, 10)).getContent()).isEmpty();

    // 7. GET version shows readiness RECOGNIZING; GET score-files & GET score-file return working
    // URL.
    mvc.perform(get("/api/v1/score-versions/" + versionId).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.readiness").value("RECOGNIZING"))
        .andExpect(jsonPath("$.uncertainElementCount").value(0));

    JsonNode list =
        body(
            mvc.perform(
                    get("/api/v1/score-versions/" + versionId + "/score-files")
                        .with(bearer(leader.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].fileId").value(fileId.toString()))
                .andExpect(jsonPath("$[0].fileUri").value(expectedFinalKey))
                .andExpect(jsonPath("$[0].downloadUrl").isString())
                .andExpect(jsonPath("$[0].downloadUrlExpiresAt").isString()));

    URI downloadUrl = URI.create(list.get(0).get("downloadUrl").asString());
    HttpResponse<byte[]> downloaded =
        http.send(
            HttpRequest.newBuilder(downloadUrl).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray());
    assertThat(downloaded.statusCode()).isEqualTo(200);
    assertThat(downloaded.body()).isEqualTo(payload);

    // Also verify GET /api/v1/score-files/{fileId}.
    mvc.perform(get("/api/v1/score-files/" + fileId).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.fileId").value(fileId.toString()))
        .andExpect(jsonPath("$.fileUri").value(expectedFinalKey))
        .andExpect(jsonPath("$.downloadUrl").isString())
        .andExpect(jsonPath("$.downloadUrlExpiresAt").isString());

    // Also verify the version saved from a published one gets ScoreFile rows sharing the fileUri.
    jobService.fail(jobs.get(0).getId(), "test_error");
    versions.publish(leader, versionId);
    UUID savedVersion = versions.saveNextVersion(leader, versionId);
    mvc.perform(
            get("/api/v1/score-versions/" + savedVersion + "/score-files")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].versionId").value(savedVersion.toString()))
        .andExpect(jsonPath("$[0].fileUri").value(expectedFinalKey));
    // Derived draft with copied files still rejects registration with DERIVED_VERSION (not
    // FILES_ALREADY_REGISTERED).
    UUID derivedWithFiles = insertDerivedDraft(leader, scoreId, savedVersion);
    assertThat(scoreFiles.findByVersionIdOrderByFileOrderAsc(derivedWithFiles)).hasSize(1);
    register(leader, derivedWithFiles, objectKey)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("DERIVED_VERSION"));
  }

  /**
   * Inserts a derived draft with its base's {@code score_file} rows, as left behind by the removed
   * draft editing API; no operation commits a derived draft any more.
   */
  private UUID insertDerivedDraft(Account author, UUID scoreId, UUID baseVersionId) {
    UUID draftId = Ids.next();
    Timestamp now = Timestamp.from(NOW);
    jdbc.update(
        "INSERT INTO score_version (version_id, score_id, base_version_id, created_by,"
            + " version_status, created_at, status_changed_at)"
            + " VALUES (?, ?, ?, ?, 'DRAFT', ?, ?)",
        draftId,
        scoreId,
        baseVersionId,
        author.userId(),
        now,
        now);
    jdbc.update(
        "INSERT INTO score_file (file_id, version_id, file_uri, file_type, file_order)"
            + " SELECT gen_random_uuid(), ?, file_uri, file_type, file_order"
            + " FROM score_file WHERE version_id = ?",
        draftId,
        baseVersionId);
    return draftId;
  }

  /**
   * Non-contiguous or duplicate fileOrder values fail registration validation with 400 errors[].
   */
  @Test
  void rejectsNonContiguousOrDuplicateFileOrdersOnRegistration() throws Exception {
    Account leader = auth.newAccount("leader");
    UUID group = org.createOrchestra(leader, "G");
    UUID scoreId = scores.createScore(leader, group, "S");
    UUID versionId = versions.createFirstDraft(leader, scoreId);
    String prefix = "uploads/" + versionId + "/" + leader.userId() + "/";

    // Single item with fileOrder=1 instead of 0.
    mvc.perform(
            post("/api/v1/score-versions/" + versionId + "/score-files")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "[{\"objectKey\":\""
                        + prefix
                        + Ids.next()
                        + "_1_1000.png\",\"fileType\":\"IMAGE\",\"fileOrder\":1}]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors").isArray())
        .andExpect(jsonPath("$.errors.length()").value(1));

    // Duplicate: fileOrder 0 and 0.
    mvc.perform(
            post("/api/v1/score-versions/" + versionId + "/score-files")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "[{\"objectKey\":\""
                        + prefix
                        + Ids.next()
                        + "_0_1000.png\",\"fileType\":\"IMAGE\",\"fileOrder\":0},"
                        + "{\"objectKey\":\""
                        + prefix
                        + Ids.next()
                        + "_0_1000.png\",\"fileType\":\"IMAGE\",\"fileOrder\":0}]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors").isArray())
        .andExpect(jsonPath("$.errors.length()").value(1));

    assertThat(scoreFiles.findByVersionIdOrderByFileOrderAsc(versionId)).isEmpty();
    assertThat(jobService.list(versionId, PageRequest.of(0, 10)).getContent()).isEmpty();
  }

  private ResultActions register(Account caller, UUID versionId, String objectKey)
      throws Exception {
    return mvc.perform(
        post("/api/v1/score-versions/" + versionId + "/score-files")
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                "[{\"objectKey\":\"" + objectKey + "\",\"fileType\":\"IMAGE\",\"fileOrder\":0}]"));
  }

  private JsonNode body(ResultActions result) throws Exception {
    return objectMapper.readTree(
        result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  private static byte[] pngBytes(int length) {
    byte[] bytes = new byte[length];
    System.arraycopy(PNG_SIGNATURE, 0, bytes, 0, PNG_SIGNATURE.length);
    Arrays.fill(bytes, PNG_SIGNATURE.length, length, (byte) 0x2A);
    return bytes;
  }
}
