package com.thewings.orchi.score;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thewings.orchi.support.AuthFixtures.Account;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** API helper for creating, deriving and publishing score versions in {@code score} tests. */
public final class ScoreVersionTestHelper {

  private final MockMvc mvc;
  private final ObjectMapper json;

  /** Creates a helper backed by {@code mvc} and {@code json}. */
  public ScoreVersionTestHelper(MockMvc mvc, ObjectMapper json) {
    this.mvc = mvc;
    this.json = json;
  }

  /** Creates a first draft version on {@code scoreId} and returns its {@code versionId}. */
  public UUID createFirstDraft(Account manager, UUID scoreId) {
    return createDraft(manager, scoreId, null, null);
  }

  /** Creates a derived draft version on {@code scoreId} and returns its {@code versionId}. */
  public UUID deriveDraft(Account manager, UUID scoreId, UUID baseVersionId) {
    return createDraft(manager, scoreId, baseVersionId, null);
  }

  /** Creates a draft version with optional {@code baseVersionId} and {@code changeSummary}. */
  public UUID createDraft(Account manager, UUID scoreId, UUID baseVersionId, String changeSummary) {
    Map<String, Object> body = new LinkedHashMap<>();
    if (baseVersionId != null) {
      body.put("baseVersionId", baseVersionId);
    }
    if (changeSummary != null) {
      body.put("changeSummary", changeSummary);
    }
    JsonNode response =
        expect(post("/api/v1/scores/" + scoreId + "/score-versions"), manager, body, 201);
    return UUID.fromString(response.get("versionId").asString());
  }

  /** Publishes {@code versionId} as {@code manager}. */
  public JsonNode publish(Account manager, UUID versionId) {
    return expect(post("/api/v1/score-versions/" + versionId + "/publish"), manager, null, 200);
  }

  /** Discards {@code versionId} as {@code caller}. */
  public JsonNode discard(Account caller, UUID versionId) {
    return expect(post("/api/v1/score-versions/" + versionId + "/discard"), caller, null, 200);
  }

  /** Creates a first draft on {@code scoreId}, publishes it and returns its {@code versionId}. */
  public UUID createAndPublishFirst(Account manager, UUID scoreId) {
    UUID versionId = createFirstDraft(manager, scoreId);
    publish(manager, versionId);
    return versionId;
  }

  private JsonNode expect(
      MockHttpServletRequestBuilder request,
      Account caller,
      Map<String, ?> body,
      int expectedStatus) {
    request.with(bearer(caller.accessToken()));
    if (body != null) {
      request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }
    try {
      MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
      String content = response.getContentAsString(StandardCharsets.UTF_8);
      if (response.getStatus() != expectedStatus) {
        throw new IllegalStateException(
            "Expected %d but got %d: %s".formatted(expectedStatus, response.getStatus(), content));
      }
      return json.readTree(content);
    } catch (IllegalStateException exception) {
      throw exception;
    } catch (Exception exception) {
      throw new IllegalStateException("Request failed", exception);
    }
  }
}
