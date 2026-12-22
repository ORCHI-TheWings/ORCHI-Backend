package com.thewings.orchi.support;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.support.AuthFixtures.Account;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Practice sessions, runs and session endings for integration tests, created through the public
 * API.
 *
 * <p>Typical use, with accounts from {@link AuthFixtures} and ready active versions from {@link
 * ScoreFixtures} and {@link RecognitionFixtures}:
 *
 * <pre>{@code
 * PracticeFixtures practice = new PracticeFixtures(mvc, objectMapper);
 * UUID sessionId = practice.createSession(member, versionId, scorePartId, startedAt);
 * UUID runId = practice.createRun(member, sessionId, 1, runStart, runEnd, feedbacks);
 * practice.endSession(member, sessionId, endedAt);
 * }</pre>
 */
public final class PracticeFixtures {

  /** Default BPM used by convenience session creation helpers. */
  public static final double DEFAULT_BPM = 96.0;

  /** Default analyzer version used by convenience feedback builders. */
  public static final String DEFAULT_ANALYZER_VERSION = "analyzer-1.0.0";

  private final MockMvc mvc;
  private final ObjectMapper json;

  /** Creates fixtures that call the application through {@code mvc}. */
  public PracticeFixtures(MockMvc mvc, ObjectMapper json) {
    this.mvc = mvc;
    this.json = json;
  }

  /**
   * Starts a practice session with a freshly generated UUIDv7 {@code sessionId} through {@code POST
   * /api/v1/users/{userId}/practice-sessions}.
   *
   * @return the {@code sessionId}
   */
  public UUID createSession(Account user, UUID versionId, UUID scorePartId, Instant startedAt) {
    UUID sessionId = Ids.next();
    createSession(user, sessionId, versionId, scorePartId, DEFAULT_BPM, startedAt);
    return sessionId;
  }

  /**
   * Starts a practice session with an explicit {@code sessionId} and {@code bpm} through {@code
   * POST /api/v1/users/{userId}/practice-sessions}.
   *
   * @return the parsed {@code PracticeSession} response JSON
   */
  public JsonNode createSession(
      Account user,
      UUID sessionId,
      UUID versionId,
      UUID scorePartId,
      double bpm,
      Instant startedAt) {
    Map<String, Object> body =
        sessionBody(sessionId, versionId, scorePartId, bpm, startedAt.toString());
    return expect(post("/api/v1/users/" + user.userId() + "/practice-sessions"), user, body, 201);
  }

  /**
   * Stores a run and its feedbacks through {@code POST
   * /api/v1/practice-sessions/{sessionId}/practice-runs}.
   *
   * @return the server-generated {@code runId}
   */
  public UUID createRun(
      Account user,
      UUID sessionId,
      int runNumber,
      Instant startedAt,
      Instant endedAt,
      List<Map<String, Object>> comprehensiveFeedbacks) {
    Map<String, Object> body =
        runBody(runNumber, startedAt.toString(), endedAt.toString(), comprehensiveFeedbacks);
    JsonNode run =
        expect(post("/api/v1/practice-sessions/" + sessionId + "/practice-runs"), user, body, 201);
    return UUID.fromString(run.get("runId").asString());
  }

  /**
   * Ends a session as {@code ENDED} through {@code POST /api/v1/practice-sessions/{sessionId}/end}.
   *
   * @return the parsed {@code PracticeSessionEndResult} response JSON
   */
  public JsonNode endSession(Account user, UUID sessionId, Instant endedAt) {
    return expect(
        post("/api/v1/practice-sessions/" + sessionId + "/end"),
        user,
        Map.of("status", "ENDED", "endedAt", endedAt.toString()),
        200);
  }

  /**
   * Ends a session as {@code ABORTED} through {@code POST
   * /api/v1/practice-sessions/{sessionId}/end}.
   *
   * @return the parsed {@code PracticeSessionEndResult} response JSON
   */
  public JsonNode abortSession(Account user, UUID sessionId) {
    return expect(
        post("/api/v1/practice-sessions/" + sessionId + "/end"),
        user,
        Map.of("status", "ABORTED"),
        200);
  }

  /**
   * Creates a session and immediately ends it as {@code ENDED} with no runs.
   *
   * @return the {@code sessionId}
   */
  public UUID createCompletedSession(
      Account user, UUID versionId, UUID scorePartId, Instant startedAt, Instant endedAt) {
    UUID sessionId = createSession(user, versionId, scorePartId, startedAt);
    endSession(user, sessionId, endedAt);
    return sessionId;
  }

  /** Builds a valid {@code PracticeSessionCreateRequest} map. */
  public static Map<String, Object> sessionBody(
      UUID sessionId, UUID versionId, UUID scorePartId, double bpm, String startedAt) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("sessionId", sessionId.toString());
    body.put("versionId", versionId.toString());
    body.put("scorePartId", scorePartId.toString());
    body.put("rangeSnapshot", Map.of("fromMeasure", 1, "toMeasure", 8));
    body.put("bpm", bpm);
    body.put("judgmentSnapshot", Map.of("pitchToleranceCents", 15, "rhythmToleranceMs", 40));
    body.put("accompanimentSnapshot", Map.of("mutedPartIds", List.of(), "guestEnabled", false));
    body.put("startedAt", startedAt);
    return body;
  }

  /** Builds a valid {@code PracticeRunCreateRequest} map. */
  public static Map<String, Object> runBody(
      int runNumber,
      String startedAt,
      String endedAt,
      List<Map<String, Object>> comprehensiveFeedbacks) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("runNumber", runNumber);
    body.put("rangeSnapshot", Map.of("fromMeasure", 1, "toMeasure", 8));
    body.put("startedAt", startedAt);
    body.put("endedAt", endedAt);
    body.put("comprehensiveFeedbacks", comprehensiveFeedbacks);
    return body;
  }

  /** Builds a valid {@code ComprehensiveFeedbackCreateRequest} map. */
  public static Map<String, Object> feedback(
      UUID measureId, UUID elementId, String metricType, String judgmentStatus, double confidence) {
    Map<String, Object> item = new LinkedHashMap<>();
    item.put("measureId", measureId.toString());
    if (elementId != null) {
      item.put("elementId", elementId.toString());
    }
    item.put("metricType", metricType);
    item.put("basisSnapshot", Map.of("targetCents", 0, "toleranceCents", 15));
    item.put("observationPayload", Map.of("observedCents", 4));
    item.put("judgmentStatus", judgmentStatus);
    item.put("confidence", confidence);
    item.put("analyzerVersion", DEFAULT_ANALYZER_VERSION);
    return item;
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
