package com.thewings.orchi.score.file;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.storage.ObjectStore;
import com.thewings.orchi.infra.s3.StorageProperties;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.score.ScoreFileRepository;
import com.thewings.orchi.score.ScoreVersionTestHelper;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import com.thewings.orchi.support.StorageFixtures;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Verifies TOCTOU defense in {@link ScoreFileService#createScoreFiles}: re-verification of the
 * copied final key and {@code 400 UPLOAD_MISMATCH} when the upload source is modified or deleted
 * between pre-copy validation and copy.
 */
class FileRegistrationToctouIT extends IntegrationTestBase {

  private static final byte[] PNG_SIGNATURE =
      new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @MockitoSpyBean ObjectStore objectStore;
  @Autowired S3Client s3Client;
  @Autowired StorageProperties storageProperties;
  @Autowired ScoreFileRepository scoreFiles;
  @Autowired JobService jobService;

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

  /** Overwriting the upload key with bogus bytes right before copy fails post-copy verification. */
  @Test
  void rejectsRegistrationAndCleansFinalObjectWhenSourceIsOverwrittenBeforeCopy() throws Exception {
    Account leader = auth.newAccount("leader");
    UUID group = org.createOrchestra(leader, "G");
    UUID scoreId = scores.createScore(leader, group, "S");
    UUID versionId = versions.createFirstDraft(leader, scoreId);

    String objectKey = issuePngUploadKey(leader, versionId, 1000);
    storage.put(objectKey, pngBytes(1000), "image/png");

    byte[] bogusSameSize = new byte[1000];
    Arrays.fill(bogusSameSize, (byte) 'X');
    doAnswer(
            invocation -> {
              // Simulate a client re-PUTting the upload key with invalid bytes after pre-copy
              // validation succeeded and right before the server copies it to the final key.
              storage.put(objectKey, bogusSameSize, "image/png");
              return invocation.callRealMethod();
            })
        .when(objectStore)
        .copy(eq(objectKey), anyString());

    mvc.perform(
            post("/api/v1/score-versions/" + versionId + "/score-files")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "[{\"objectKey\":\""
                        + objectKey
                        + "\",\"fileType\":\"IMAGE\",\"fileOrder\":0}]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("UPLOAD_MISMATCH"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/upload-mismatch"));

    String finalKey = "scores/" + scoreId + "/versions/" + versionId + "/files/0.png";
    assertThat(scoreFiles.findByVersionIdOrderByFileOrderAsc(versionId)).isEmpty();
    assertThat(jobService.list(versionId, PageRequest.of(0, 10)).getContent()).isEmpty();
    assertThat(objectStore.head(finalKey)).isEmpty();
  }

  /** Deleting the upload key between validation and copy returns 400 UPLOAD_MISMATCH, not 500. */
  @Test
  void rejectsRegistrationWithUploadMismatchWhenSourceDisappearsBeforeCopy() throws Exception {
    Account leader = auth.newAccount("leader");
    UUID group = org.createOrchestra(leader, "G");
    UUID scoreId = scores.createScore(leader, group, "S");
    UUID versionId = versions.createFirstDraft(leader, scoreId);

    String objectKey = issuePngUploadKey(leader, versionId, 1000);
    storage.put(objectKey, pngBytes(1000), "image/png");

    doAnswer(
            invocation -> {
              objectStore.delete(objectKey);
              return invocation.callRealMethod();
            })
        .when(objectStore)
        .copy(eq(objectKey), anyString());

    mvc.perform(
            post("/api/v1/score-versions/" + versionId + "/score-files")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "[{\"objectKey\":\""
                        + objectKey
                        + "\",\"fileType\":\"IMAGE\",\"fileOrder\":0}]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("UPLOAD_MISMATCH"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/upload-mismatch"));

    String finalKey = "scores/" + scoreId + "/versions/" + versionId + "/files/0.png";
    assertThat(scoreFiles.findByVersionIdOrderByFileOrderAsc(versionId)).isEmpty();
    assertThat(jobService.list(versionId, PageRequest.of(0, 10)).getContent()).isEmpty();
    assertThat(objectStore.head(finalKey)).isEmpty();
  }

  private String issuePngUploadKey(Account caller, UUID versionId, long byteSize) throws Exception {
    String response =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/score-files/upload-urls")
                    .with(bearer(caller.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                            + "\"byteSize\":"
                            + byteSize
                            + ",\"fileOrder\":0}]"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode item = objectMapper.readTree(response).get(0);
    return item.get("objectKey").asString();
  }

  private static byte[] pngBytes(int length) {
    byte[] bytes = new byte[length];
    System.arraycopy(PNG_SIGNATURE, 0, bytes, 0, PNG_SIGNATURE.length);
    Arrays.fill(bytes, PNG_SIGNATURE.length, length, (byte) 0x2A);
    return bytes;
  }
}
