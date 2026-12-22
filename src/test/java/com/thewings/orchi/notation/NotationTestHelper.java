package com.thewings.orchi.notation;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.AuthFixtures.Account;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Shared upload/registration helper for notation integration tests. */
final class NotationTestHelper {

  private static final byte[] PNG_SIGNATURE =
      new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

  private final MockMvc mvc;
  private final ObjectMapper json;
  private final HttpClient http = HttpClient.newHttpClient();

  NotationTestHelper(MockMvc mvc, ObjectMapper json) {
    this.mvc = mvc;
    this.json = json;
  }

  /**
   * Issues an upload URL, uploads a valid PNG to MinIO and registers it on {@code versionId},
   * leaving a {@code QUEUED} {@code RECOGNITION} job on the version.
   *
   * @return the registered {@code ScoreFile} JSON object
   */
  JsonNode uploadAndRegisterPng(Account author, UUID versionId) throws Exception {
    byte[] payload = pngBytes(256);
    String uploadUrlBody =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/score-files/upload-urls")
                    .with(bearer(author.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                            + "\"byteSize\":"
                            + payload.length
                            + ",\"fileOrder\":0}]"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode issued = json.readTree(uploadUrlBody).get(0);
    URI uploadUrl = URI.create(issued.get("uploadUrl").asString());
    String objectKey = issued.get("objectKey").asString();

    HttpResponse<Void> putResponse =
        http.send(
            HttpRequest.newBuilder(uploadUrl)
                .header("Content-Type", "image/png")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build(),
            HttpResponse.BodyHandlers.discarding());
    assertThat(putResponse.statusCode()).isEqualTo(200);

    String registeredBody =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/score-files")
                    .with(bearer(author.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "[{\"objectKey\":\""
                            + objectKey
                            + "\",\"fileType\":\"IMAGE\",\"fileOrder\":0}]"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    return json.readTree(registeredBody).get(0);
  }

  private static byte[] pngBytes(int length) {
    byte[] bytes = new byte[length];
    System.arraycopy(PNG_SIGNATURE, 0, bytes, 0, PNG_SIGNATURE.length);
    Arrays.fill(bytes, PNG_SIGNATURE.length, length, (byte) 0x2A);
    return bytes;
  }
}
