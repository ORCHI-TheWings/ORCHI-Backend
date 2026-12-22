package com.thewings.orchi.support;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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

/**
 * Scores, parts and instruments for integration tests, created and read through the public API.
 *
 * <p>Typical use, with accounts from {@link AuthFixtures} and groups from {@link OrgFixtures}:
 *
 * <pre>{@code
 * ScoreFixtures scores = new ScoreFixtures(mvc, objectMapper);
 * UUID score = scores.createScore(partLeader, violins, "1악장");
 * UUID instrument = scores.firstInstrumentId(partLeader);
 * UUID part = scores.createScorePart(partLeader, score, "1st", instrument);
 * }</pre>
 */
public final class ScoreFixtures {

  /** Song title of every score made by {@link #createScore(Account, UUID, String)}. */
  public static final String SONG_TITLE = "교향곡";

  private final MockMvc mvc;
  private final ObjectMapper json;

  /** Creates fixtures that call the application through {@code mvc}. */
  public ScoreFixtures(MockMvc mvc, ObjectMapper json) {
    this.mvc = mvc;
    this.json = json;
  }

  /**
   * Creates an {@code UPLOADED} score with the song title {@link #SONG_TITLE} through {@code POST
   * /api/v1/part-groups/{groupId}/scores}.
   *
   * @param manager a LEADER who manages the group
   * @return the score ID
   */
  public UUID createScore(Account manager, UUID groupId, String title) {
    return createScore(manager, groupId, title, SONG_TITLE, "UPLOADED");
  }

  /**
   * Creates a score through {@code POST /api/v1/part-groups/{groupId}/scores}.
   *
   * @param manager a LEADER who manages the group
   * @param sourceType {@code UPLOADED} or {@code PROVIDED}
   * @return the score ID
   */
  public UUID createScore(
      Account manager, UUID groupId, String title, String songTitle, String sourceType) {
    JsonNode score =
        expect(
            post("/api/v1/part-groups/" + groupId + "/scores"),
            manager,
            Map.of("title", title, "songTitle", songTitle, "sourceType", sourceType),
            201);
    return UUID.fromString(score.get("scoreId").asString());
  }

  /**
   * Adds a part without an instrument through {@code POST /api/v1/scores/{scoreId}/score-parts}.
   *
   * @param manager a LEADER who manages the score's group
   * @return the part ID
   */
  public UUID createScorePart(Account manager, UUID scoreId, String partName) {
    return createScorePart(manager, scoreId, partName, null);
  }

  /**
   * Adds a part through {@code POST /api/v1/scores/{scoreId}/score-parts}.
   *
   * @param manager a LEADER who manages the score's group
   * @param instrumentId a seeded instrument, or {@code null} for none
   * @return the part ID
   */
  public UUID createScorePart(Account manager, UUID scoreId, String partName, UUID instrumentId) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("partName", partName);
    if (instrumentId != null) {
      body.put("instrumentId", instrumentId);
    }
    JsonNode part = expect(post("/api/v1/scores/" + scoreId + "/score-parts"), manager, body, 201);
    return UUID.fromString(part.get("scorePartId").asString());
  }

  /**
   * Returns the ID of the first seeded instrument, read through {@code GET /api/v1/instruments}.
   */
  public UUID firstInstrumentId(Account caller) {
    JsonNode instruments = expect(get("/api/v1/instruments"), caller, null, 200);
    return UUID.fromString(instruments.get(0).get("instrumentId").asString());
  }

  /** Sends {@code request} as {@code caller} with an optional JSON body and checks the status. */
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
