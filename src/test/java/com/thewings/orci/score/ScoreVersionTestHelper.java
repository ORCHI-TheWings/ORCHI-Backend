package com.thewings.orci.score;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thewings.orci.support.AuthFixtures.Account;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** API helper for creating score versions and saving edits on them in integration tests. */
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
    JsonNode response =
        expect(post("/api/v1/scores/" + scoreId + "/score-versions"), manager, Map.of(), 201);
    return UUID.fromString(response.get("versionId").asString());
  }

  /** Publishes the draft {@code versionId} as {@code manager} by saving it without edits. */
  public JsonNode publish(Account manager, UUID versionId) {
    return saveEdits(manager, versionId, Map.of("baseVersionStatus", "DRAFT"));
  }

  /** Saves {@code body} on {@code versionId} and returns the resulting active version. */
  public JsonNode saveEdits(Account manager, UUID versionId, Map<String, ?> body) {
    return expect(post("/api/v1/score-versions/" + versionId + "/save-edits"), manager, body, 200);
  }

  /**
   * Replaces the active version {@code activeVersionId} with a new one by saving {@link
   * #sharedMemoEdit()} and returns the new {@code versionId}.
   */
  public UUID saveNextVersion(Account manager, UUID activeVersionId) {
    return UUID.fromString(
        saveEdits(manager, activeVersionId, sharedMemoEdit()).get("versionId").asString());
  }

  /**
   * Returns a save request on an {@code ACTIVE} version that adds one shared memo without a
   * measure, the smallest edit that also works on a version without measures.
   */
  public static Map<String, Object> sharedMemoEdit() {
    Map<String, Object> memo =
        Map.of(
            "sourcePosition",
            Map.of("page", 0, "x", 0, "y", 0),
            "annotationType",
            "MEMO",
            "contentPayload",
            Map.of("text", "새 버전"));
    return Map.of("baseVersionStatus", "ACTIVE", "annotations", Map.of("create", List.of(memo)));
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
