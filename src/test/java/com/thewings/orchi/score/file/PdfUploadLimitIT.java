package com.thewings.orchi.score.file;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.score.ScoreVersionTestHelper;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** Verifies per-type upload size limits when {@code application/pdf} is enabled. */
@TestPropertySource(
    properties = "orchi.upload.allowed-content-types=image/jpeg,image/png,application/pdf")
class PdfUploadLimitIT extends IntegrationTestBase {

  private static final long TWENTY_MB = 20L * 1024L * 1024L;
  private static final long FIFTY_MB_PLUS_ONE = 50L * 1024L * 1024L + 1L;
  private static final long SIXTEEN_MB = 16L * 1024L * 1024L;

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

  /** PDF uses {@code orchi.upload.max-pdf-bytes} (50MB) while images still use 15MB. */
  @Test
  void pdfUsesMaxPdfBytesWhileImagesKeepMaxBytesLimit() throws Exception {
    Account leader = auth.newAccount("leader");
    UUID group = org.createOrchestra(leader, "G");
    UUID scoreId = scores.createScore(leader, group, "S");
    UUID draftId = versions.createFirstDraft(leader, scoreId);

    // 20MB PDF exceeds image max-bytes (15MB) but is within max-pdf-bytes (50MB) -> 200.
    mvc.perform(
            post("/api/v1/score-versions/" + draftId + "/score-files/upload-urls")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "[{\"fileType\":\"PDF\",\"contentType\":\"application/pdf\","
                        + "\"byteSize\":"
                        + TWENTY_MB
                        + ",\"fileOrder\":0}]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].objectKey").isString());

    // 50MB + 1 PDF exceeds max-pdf-bytes -> 400 UPLOAD_LIMIT_EXCEEDED.
    mvc.perform(
            post("/api/v1/score-versions/" + draftId + "/score-files/upload-urls")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "[{\"fileType\":\"PDF\",\"contentType\":\"application/pdf\","
                        + "\"byteSize\":"
                        + FIFTY_MB_PLUS_ONE
                        + ",\"fileOrder\":0}]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("UPLOAD_LIMIT_EXCEEDED"));

    // 16MB PNG still exceeds image max-bytes (15MB) -> 400 UPLOAD_LIMIT_EXCEEDED.
    mvc.perform(
            post("/api/v1/score-versions/" + draftId + "/score-files/upload-urls")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                        + "\"byteSize\":"
                        + SIXTEEN_MB
                        + ",\"fileOrder\":0}]"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("UPLOAD_LIMIT_EXCEEDED"));
  }
}
