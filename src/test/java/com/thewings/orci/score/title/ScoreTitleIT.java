package com.thewings.orci.score.title;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.FakeTitleServer;
import com.thewings.orci.support.FakeTitleServer.Received;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * Title recognition (specification §5.6 제목 인식) against a stand-in for the AI server: who may ask,
 * what is sent on, the limits of the body and how the answers of the AI server reach the app.
 */
class ScoreTitleIT extends IntegrationTestBase {

  private static final int LIMIT = 4096;
  private static final byte[] IMAGE = "not really a png".getBytes(StandardCharsets.UTF_8);
  private static final FakeTitleServer AI = new FakeTitleServer();

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  AuthFixtures auth;

  OrgFixtures org;

  @DynamicPropertySource
  static void titleServer(DynamicPropertyRegistry registry) {
    registry.add("orci.title.endpoint", AI::baseUrl);
    registry.add("orci.title.token", () -> "test-title-token");
    registry.add("orci.title.timeout", () -> "500ms");
    registry.add("orci.upload.max-bytes", () -> LIMIT + "B");
  }

  @AfterAll
  static void stopServer() {
    AI.close();
  }

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    AI.reset();
  }

  /** The managers of a group get the title on one line; the image goes on unchanged. */
  @Test
  void managerGetsTheTitleOnOneLine() throws Exception {
    Account c = auth.newAccount("c");
    Account l = auth.newAccount("l");
    UUID r = org.createOrchestra(c, "R");
    UUID p = org.createSubGroup(c, r, "P", l.userId());
    AI.answer(200, FakeTitleServer.titleJson("봄날의\n기억"));

    for (Account manager : new Account[] {l, c}) {
      recognize(manager, p, MediaType.IMAGE_PNG, IMAGE)
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.title").value("봄날의 기억"));
    }

    assertThat(AI.received()).hasSize(2);
    Received sent = AI.received().get(0);
    assertThat(sent.authorization()).isEqualTo("Bearer test-title-token");
    assertThat(sent.contentType()).isEqualTo("image/png");
    assertThat(sent.body()).isEqualTo(IMAGE);
  }

  /** No title read is a normal answer with {@code title: null}, not an error. */
  @Test
  void noTitleIsNull() throws Exception {
    Account c = auth.newAccount("c");
    UUID r = org.createOrchestra(c, "R");

    for (String reason : new String[] {"no_title_region", "needs_review"}) {
      AI.answer(200, FakeTitleServer.noTitleJson(reason));
      String body =
          recognize(c, r, MediaType.IMAGE_JPEG, IMAGE)
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString();
      assertThat(objectMapper.readTree(body).propertyNames()).as(reason).containsExactly("title");
      assertThat(objectMapper.readTree(body).get("title").isNull()).as(reason).isTrue();
    }
  }

  /** Only those who may create a score in the group; nothing reaches the AI server otherwise. */
  @Test
  void onlyManagersMayAsk() throws Exception {
    Account c = auth.newAccount("c");
    Account l = auth.newAccount("l");
    Account m = auth.newAccount("m");
    UUID r = org.createOrchestra(c, "R");
    UUID p = org.createSubGroup(c, r, "P", l.userId());
    org.addMember(l, p, m.userId());

    // A MEMBER, a part leader asking for the top group, a stranger and a request without a token.
    recognize(m, p, MediaType.IMAGE_PNG, IMAGE).andExpect(status().isForbidden());
    recognize(l, r, MediaType.IMAGE_PNG, IMAGE).andExpect(status().isForbidden());
    Account outsider = auth.newAccount("o");
    recognize(outsider, p, MediaType.IMAGE_PNG, IMAGE).andExpect(status().isNotFound());
    mvc.perform(
            post("/api/v1/part-groups/{groupId}/scores/recognize-title", p)
                .contentType(MediaType.IMAGE_PNG)
                .content(IMAGE))
        .andExpect(status().isUnauthorized());

    assertThat(AI.received()).isEmpty();
  }

  /** JPEG and PNG only, up to the image upload limit, and not empty. */
  @Test
  void bodyLimits() throws Exception {
    Account c = auth.newAccount("c");
    UUID r = org.createOrchestra(c, "R");

    recognize(c, r, MediaType.APPLICATION_PDF, IMAGE).andExpect(status().isUnsupportedMediaType());
    recognize(c, r, MediaType.APPLICATION_JSON, IMAGE).andExpect(status().isUnsupportedMediaType());
    recognize(c, r, MediaType.IMAGE_PNG, new byte[LIMIT + 1])
        .andExpect(status().isContentTooLarge())
        .andExpect(jsonPath("$.code").doesNotExist());
    recognize(c, r, MediaType.IMAGE_PNG, new byte[0])
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_IMAGE"));
    assertThat(AI.received()).isEmpty();

    // Exactly the limit goes through.
    recognize(c, r, MediaType.IMAGE_PNG, new byte[LIMIT]).andExpect(status().isOk());
    assertThat(AI.received()).hasSize(1);
    assertThat(AI.received().get(0).body()).hasSize(LIMIT);
  }

  /** What the AI server rejects or fails to answer, as the app sees it. */
  @Test
  void answersOfTheAiServer() throws Exception {
    Account c = auth.newAccount("c");
    UUID r = org.createOrchestra(c, "R");

    AI.answer(422, "{\"error\":\"invalid_image\"}");
    recognize(c, r, MediaType.IMAGE_PNG, IMAGE)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_IMAGE"));

    AI.answer(413, "{\"error\":\"image_too_large\"}");
    recognize(c, r, MediaType.IMAGE_PNG, IMAGE).andExpect(status().isContentTooLarge());

    for (int failure : new int[] {401, 500}) {
      AI.answer(failure, "{\"error\":\"x\"}");
      recognize(c, r, MediaType.IMAGE_PNG, IMAGE)
          .andExpect(status().isServiceUnavailable())
          .andExpect(jsonPath("$.code").value("TITLE_RECOGNITION_UNAVAILABLE"))
          .andExpect(
              jsonPath("$.type").value("https://orchi.fun/problems/title-recognition-unavailable"));
    }
  }

  private ResultActions recognize(Account account, UUID groupId, MediaType type, byte[] body)
      throws Exception {
    return mvc.perform(
        post("/api/v1/part-groups/{groupId}/scores/recognize-title", groupId)
            .with(bearer(account.accessToken()))
            .contentType(type)
            .content(body));
  }
}
