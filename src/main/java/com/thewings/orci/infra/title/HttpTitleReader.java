package com.thewings.orci.infra.title;

import com.thewings.orci.common.error.ApiErrorCode;
import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.score.title.TitleReader;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Calls {@code POST /v1/score-title} of the AI server (AI integration specification §5.7): the
 * image bytes go as the body and the answer carries {@code title}, {@code confidence}, {@code
 * boxes} and {@code reason}. Only {@code title} is used; it is {@code null} unless {@code reason}
 * is {@code ok}.
 */
public class HttpTitleReader implements TitleReader {

  private static final Logger LOG = LoggerFactory.getLogger(HttpTitleReader.class);
  private static final String PATH = "/v1/score-title";

  private final TitleProperties properties;
  private final HttpClient client;
  private final ObjectMapper objectMapper;

  /**
   * Creates the reader.
   *
   * @param properties address, token and time limit
   * @param client the HTTP client to send with
   * @param objectMapper parses the answer
   */
  public HttpTitleReader(TitleProperties properties, HttpClient client, ObjectMapper objectMapper) {
    this.properties = properties;
    this.client = client;
    this.objectMapper = objectMapper;
  }

  @Override
  public Optional<String> read(byte[] image, String contentType) {
    if (!properties.enabled()) {
      throw unavailable();
    }
    HttpRequest request =
        HttpRequest.newBuilder(endpoint())
            .timeout(properties.timeout())
            .header("Authorization", "Bearer " + properties.token())
            .header("Content-Type", contentType)
            .POST(HttpRequest.BodyPublishers.ofByteArray(image))
            .build();
    HttpResponse<byte[]> response;
    try {
      response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    } catch (IOException exception) {
      // A refused connection and a timeout both end here.
      LOG.warn("Title recognition request failed: {}", exception.toString());
      throw unavailable();
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw unavailable();
    }
    return switch (response.statusCode()) {
      case 200 -> titleOf(response.body());
      case 413 -> throw new DomainException(HttpProblem.CONTENT_TOO_LARGE);
      case 422 -> throw new DomainException(ApiErrorCode.INVALID_IMAGE);
      default -> {
        // 401 is a wrong token and 415 cannot follow from a JPEG or PNG: both are ours to fix.
        LOG.warn("Title recognition answered {}", response.statusCode());
        throw unavailable();
      }
    };
  }

  private URI endpoint() {
    String base = properties.endpoint().strip();
    return URI.create((base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + PATH);
  }

  private Optional<String> titleOf(byte[] body) {
    JsonNode title;
    try {
      title = objectMapper.readTree(body).path("title");
    } catch (JacksonException exception) {
      LOG.warn("Title recognition answered a body that is not JSON");
      throw unavailable();
    }
    return title.isString() ? Optional.of(title.asString()) : Optional.empty();
  }

  private static DomainException unavailable() {
    return new DomainException(ApiErrorCode.TITLE_RECOGNITION_UNAVAILABLE);
  }
}
