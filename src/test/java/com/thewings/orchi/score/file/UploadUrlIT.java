package com.thewings.orchi.score.file;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.score.ScoreVersionTestHelper;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-36: upload URL issuance enforces configured count, content-type, size and author limits. */
class UploadUrlIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
  }

  /**
   * AT-36: default upload limits reject PDF, 2 PNGs, >15MB, and non-author manager; accept 1 PNG.
   */
  @Test
  void uploadUrlsFollowConfiguredLimits() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID draftId = versions.createFirstDraft(leader, scoreId);

    // 1. PDF rejected by default allowed-content-types (image/jpeg, image/png).
    requestUploadUrls(
            leader,
            draftId,
            "[{\"fileType\":\"PDF\",\"contentType\":\"application/pdf\","
                + "\"byteSize\":1000,\"fileOrder\":0}]")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("UPLOAD_LIMIT_EXCEEDED"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/upload-limit-exceeded"));

    // 2. Two PNGs rejected by default max-files (1).
    requestUploadUrls(
            leader,
            draftId,
            "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                + "\"byteSize\":1000,\"fileOrder\":0},"
                + "{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                + "\"byteSize\":1000,\"fileOrder\":1}]")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("UPLOAD_LIMIT_EXCEEDED"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/upload-limit-exceeded"));

    // 3. Single PNG over 15MB (16777216 bytes) rejected by default max-bytes.
    requestUploadUrls(
            leader,
            draftId,
            "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                + "\"byteSize\":16777216,\"fileOrder\":0}]")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("UPLOAD_LIMIT_EXCEEDED"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/upload-limit-exceeded"));

    // 4. Valid single PNG within limits -> 200 with uploadUrl, objectKey, expiresAt.
    String validBody =
        "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
            + "\"byteSize\":1000,\"fileOrder\":0}]";
    ResultActions ok =
        requestUploadUrls(leader, draftId, validBody)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].uploadUrl").isString())
            .andExpect(jsonPath("$[0].objectKey").isString())
            .andExpect(jsonPath("$[0].expiresAt").isString());
    JsonNode item =
        objectMapper
            .readTree(ok.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8))
            .get(0);
    assertThat(item.get("objectKey").asString())
        .startsWith("uploads/" + draftId + "/" + leader.userId() + "/");

    // 5. Another manager C (not author) -> 403.
    requestUploadUrls(conductor, draftId, validBody).andExpect(status().isForbidden());
  }

  /** Non-contiguous or duplicate fileOrder values fail validation with 400 and errors[]. */
  @Test
  void rejectsNonContiguousOrDuplicateFileOrders() throws Exception {
    Account leader = auth.newAccount("leader");
    UUID group = org.createOrchestra(leader, "G");
    UUID scoreId = scores.createScore(leader, group, "S");
    UUID draftId = versions.createFirstDraft(leader, scoreId);

    // Single item with fileOrder=1 instead of 0.
    requestUploadUrls(
            leader,
            draftId,
            "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                + "\"byteSize\":1000,\"fileOrder\":1}]")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors").isArray())
        .andExpect(jsonPath("$.errors.length()").value(1));

    // Gap: fileOrder 0 and 2 (missing 1).
    requestUploadUrls(
            leader,
            draftId,
            "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                + "\"byteSize\":1000,\"fileOrder\":0},"
                + "{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                + "\"byteSize\":1000,\"fileOrder\":2}]")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors").isArray())
        .andExpect(jsonPath("$.errors.length()").value(1));

    // Duplicate: fileOrder 0 and 0.
    requestUploadUrls(
            leader,
            draftId,
            "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                + "\"byteSize\":1000,\"fileOrder\":0},"
                + "{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                + "\"byteSize\":1000,\"fileOrder\":0}]")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors").isArray())
        .andExpect(jsonPath("$.errors.length()").value(1));
  }

  private ResultActions requestUploadUrls(Account caller, UUID versionId, String jsonBody)
      throws Exception {
    return mvc.perform(
        post("/api/v1/score-versions/" + versionId + "/score-files/upload-urls")
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(jsonBody));
  }
}
