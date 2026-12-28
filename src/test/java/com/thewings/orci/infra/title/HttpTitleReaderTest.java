package com.thewings.orci.infra.title;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thewings.orci.common.error.ApiErrorCode;
import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.common.error.ProblemCode;
import com.thewings.orci.support.FakeTitleServer;
import com.thewings.orci.support.FakeTitleServer.Received;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The client of the title recognition API (AI integration specification §5.7). */
class HttpTitleReaderTest {

  private static final byte[] IMAGE = "not really a png".getBytes(StandardCharsets.UTF_8);

  FakeTitleServer server;

  @BeforeEach
  void startServer() {
    server = new FakeTitleServer();
  }

  @AfterEach
  void stopServer() {
    server.close();
  }

  @Test
  void sendsTheImageWithTheTokenAndReturnsTheTitle() {
    server.answer(200, FakeTitleServer.titleJson("봄날의\n기억"));

    assertThat(reader(server.baseUrl()).read(IMAGE, "image/png")).contains("봄날의\n기억");

    assertThat(server.received()).hasSize(1);
    Received request = server.received().get(0);
    assertThat(request.authorization()).isEqualTo("Bearer secret-token");
    assertThat(request.contentType()).isEqualTo("image/png");
    assertThat(request.body()).isEqualTo(IMAGE);
  }

  @Test
  void acceptsAnEndpointWithATrailingSlash() {
    assertThat(reader(server.baseUrl() + "/").read(IMAGE, "image/jpeg")).contains("봄날의 기억");
    assertThat(server.received().get(0).contentType()).isEqualTo("image/jpeg");
  }

  @Test
  void returnsNoTitleWhenTheServerReadNone() {
    for (String reason : new String[] {"no_title_region", "needs_review"}) {
      server.answer(200, FakeTitleServer.noTitleJson(reason));
      assertThat(reader(server.baseUrl()).read(IMAGE, "image/png")).as(reason).isEmpty();
    }
  }

  @Test
  void mapsTheRejectionsOfTheImage() {
    server.answer(422, "{\"error\":\"invalid_image\"}");
    assertRejected(server.baseUrl(), ApiErrorCode.INVALID_IMAGE);

    server.answer(413, "{\"error\":\"image_too_large\"}");
    assertRejected(server.baseUrl(), HttpProblem.CONTENT_TOO_LARGE);
  }

  @Test
  void isUnavailableWhenTheServerCannotAnswer() {
    // A wrong token, a server failure and a body that is not JSON.
    server.answer(401, "{\"error\":\"unauthorized\"}");
    assertRejected(server.baseUrl(), ApiErrorCode.TITLE_RECOGNITION_UNAVAILABLE);
    server.answer(500, "Internal Server Error");
    assertRejected(server.baseUrl(), ApiErrorCode.TITLE_RECOGNITION_UNAVAILABLE);
    server.answer(200, "<html>proxy error</html>");
    assertRejected(server.baseUrl(), ApiErrorCode.TITLE_RECOGNITION_UNAVAILABLE);

    // Slower than the time limit.
    server.answerAfter(Duration.ofSeconds(2), 200, FakeTitleServer.titleJson("늦은 답"));
    assertRejected(server.baseUrl(), ApiErrorCode.TITLE_RECOGNITION_UNAVAILABLE);

    // Nothing listens at the address.
    String closed = server.baseUrl();
    server.close();
    assertRejected(closed, ApiErrorCode.TITLE_RECOGNITION_UNAVAILABLE);
  }

  @Test
  void isUnavailableWithoutAnEndpointAndSendsNothing() {
    for (String endpoint : new String[] {null, "", "  "}) {
      assertRejected(endpoint, ApiErrorCode.TITLE_RECOGNITION_UNAVAILABLE);
    }
    assertThat(server.received()).isEmpty();
  }

  private static void assertRejected(String endpoint, ProblemCode expected) {
    assertThatThrownBy(() -> reader(endpoint).read(IMAGE, "image/png"))
        .isInstanceOfSatisfying(
            DomainException.class,
            exception -> assertThat(exception.problem()).isEqualTo(expected));
  }

  private static HttpTitleReader reader(String endpoint) {
    TitleProperties properties =
        new TitleProperties(endpoint, "secret-token", Duration.ofMillis(500));
    HttpClient client =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(properties.timeout())
            .build();
    return new HttpTitleReader(properties, client, JsonMapper.builder().build());
  }
}
