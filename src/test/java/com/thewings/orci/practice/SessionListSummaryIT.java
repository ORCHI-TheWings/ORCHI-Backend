package com.thewings.orci.practice;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.notation.RecognitionStatus;
import com.thewings.orci.score.ScoreVersion;
import com.thewings.orci.score.ScoreVersionRepository;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.score.VersionStatus;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.PracticeFixtures;
import com.thewings.orci.support.RecognitionFixtures;
import com.thewings.orci.support.RecognitionFixtures.ElementSpec;
import com.thewings.orci.support.RecognitionFixtures.MeasureSpec;
import com.thewings.orci.support.RecognitionFixtures.Spec;
import com.thewings.orci.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-11 to AT-16: result summary and range display numbers of practice session responses. */
class SessionListSummaryIT extends IntegrationTestBase {

  private static final Instant START = NOW.minusSeconds(3600);

  /** Contract C-2 example, produced by {@link #recordExampleRuns}. */
  private static final String EXAMPLE_SUMMARY =
      """
      {
        "accuracy": 0.2,
        "judgmentCounts": {
          "WITHIN": 1, "OUT_OF_RANGE": 2, "MISSED": 2,
          "DEFERRED": 1, "UNSUPPORTED": 0, "NOT_EVALUATED": 0
        },
        "problemMeasureCount": 3,
        "problemRangeCount": 2
      }
      """;

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired JobService jobService;
  @Autowired JsonPayloads jsonPayloads;
  @Autowired ScoreVersionRepository scoreVersions;
  @Autowired PlatformTransactionManager txManager;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;
  RecognitionFixtures recognition;
  PracticeFixtures practice;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    recognition = new RecognitionFixtures(measures, elements, jobService, jsonPayloads);
    practice = new PracticeFixtures(mvc, objectMapper);
  }

  /** AT-11: the summary is the same in the end, list and get responses and matches the report. */
  @Test
  void summaryMatchesReport() throws Exception {
    Music music = publishedMusic("1", "2", "3", "4");
    Account member = music.member();
    UUID sessionId = practice.createSession(member, music.versionId(), music.partId(), START);
    recordExampleRuns(member, sessionId, music.measureIds());

    JsonNode ended = practice.endSession(member, sessionId, START.plusSeconds(1200));

    JsonNode expected = objectMapper.readTree(EXAMPLE_SUMMARY);
    assertThat(ended.get("session").get("resultSummary")).isEqualTo(expected);
    Map<UUID, JsonNode> listed = listSessions(member);
    assertThat(listed).containsOnlyKeys(sessionId);
    assertThat(listed.get(sessionId).get("resultSummary")).isEqualTo(expected);
    assertThat(getJson(member, "/api/v1/practice-sessions/" + sessionId).get("resultSummary"))
        .isEqualTo(expected);

    JsonNode report = getReport(member, sessionId);
    JsonNode summaryPayload = report.get("summaryPayload");
    assertThat(summaryPayload.get("schemaVersion").asInt()).isEqualTo(1);
    assertThat(summaryPayload.get("problemMeasureCount").isInt()).isTrue();
    assertThat(summaryPayload.get("problemMeasureCount").asInt()).isEqualTo(3);
    assertThat(report.get("problemRanges").get("ranges").size()).isEqualTo(2);
    for (JudgmentStatus status : JudgmentStatus.values()) {
      int total = 0;
      for (JsonNode metricCounts : summaryPayload.get("byMetricType")) {
        total += metricCounts.path(status.name()).asInt(0);
      }
      assertThat(total)
          .as(status.name())
          .isEqualTo(expected.get("judgmentCounts").get(status.name()).asInt());
    }
  }

  /** AT-12: no report gives a null summary; a report without judgments only a null accuracy. */
  @Test
  void sessionsWithoutReportOrJudgment() throws Exception {
    Music music = publishedMusic("1", "2");
    Account member = music.member();

    final UUID inProgress =
        practice.createSession(member, music.versionId(), music.partId(), START);
    final UUID withoutRuns =
        practice.createCompletedSession(
            member, music.versionId(), music.partId(), START, START.plusSeconds(600));

    UUID deferredOnly = practice.createSession(member, music.versionId(), music.partId(), START);
    practice.createRun(
        member,
        deferredOnly,
        1,
        START.plusSeconds(60),
        START.plusSeconds(300),
        List.of(
            PracticeFixtures.feedback(
                music.measureIds().getFirst(), null, "PITCH", "DEFERRED", 0.5)));
    practice.endSession(member, deferredOnly, START.plusSeconds(600));

    UUID withoutFeedback = practice.createSession(member, music.versionId(), music.partId(), START);
    practice.createRun(
        member, withoutFeedback, 1, START.plusSeconds(60), START.plusSeconds(300), List.of());
    practice.endSession(member, withoutFeedback, START.plusSeconds(600));

    Map<UUID, JsonNode> listed = listSessions(member);

    assertThat(listed).containsOnlyKeys(inProgress, withoutRuns, deferredOnly, withoutFeedback);
    assertNullField(listed.get(inProgress), "resultSummary");
    assertNullField(listed.get(withoutRuns), "resultSummary");
    assertThat(listed.get(deferredOnly).get("resultSummary")).isEqualTo(summaryWithoutAccuracy(1));
    assertThat(listed.get(withoutFeedback).get("resultSummary"))
        .isEqualTo(summaryWithoutAccuracy(0));
  }

  /** AT-13: listing 20 sessions runs as many SQL statements as listing one. */
  @Test
  void queryCountDoesNotGrowWithSessions() throws Exception {
    Music music = publishedMusic("1", "2", "3", "4");
    Account single = music.member();
    Account many = auth.newAccount("many");
    org.addMember(music.leader(), music.groupId(), many.userId());

    createEndedSessionWithRange(single, music, START);
    for (int i = 0; i < 20; i++) {
      createEndedSessionWithRange(many, music, START.plusSeconds(i));
    }

    List<Map<UUID, JsonNode>> pages = new ArrayList<>();
    final List<String> singleSql = SqlCapture.capture(() -> pages.add(listSessions(single)));
    final List<String> manySql = SqlCapture.capture(() -> pages.add(listSessions(many)));

    assertThat(pages.get(0)).hasSize(1);
    assertThat(pages.get(1)).hasSize(20);
    for (Map<UUID, JsonNode> page : pages) {
      assertThat(page.values())
          .allSatisfy(
              session -> {
                assertThat(session.hasNonNull("resultSummary")).isTrue();
                assertThat(session.hasNonNull("rangeDisplayNumbers")).isTrue();
              });
    }
    assertThat(singleSql).isNotEmpty();
    assertThat(manySql).hasSameSizeAs(singleSql);
  }

  /** AT-14: a report stored before {@code problemMeasureCount} existed gives a null summary. */
  @Test
  void reportsBeforeThisChangeHaveNoSummary() throws Exception {
    Music music = publishedMusic("1", "2", "3", "4");
    Account member = music.member();
    UUID oldSession = practice.createSession(member, music.versionId(), music.partId(), START);
    recordExampleRuns(member, oldSession, music.measureIds());
    practice.endSession(member, oldSession, START.plusSeconds(1200));
    UUID newSession = practice.createSession(member, music.versionId(), music.partId(), START);
    recordExampleRuns(member, newSession, music.measureIds());
    practice.endSession(member, newSession, START.plusSeconds(1200));
    assertThat(
            jdbc.update(
                "UPDATE practice_report"
                    + " SET summary_payload = summary_payload - 'problemMeasureCount'"
                    + " WHERE session_id = ?",
                oldSession))
        .isEqualTo(1);

    Map<UUID, JsonNode> listed = listSessions(member);

    assertThat(listed).containsOnlyKeys(oldSession, newSession);
    assertNullField(listed.get(oldSession), "resultSummary");
    assertThat(listed.get(newSession).get("resultSummary"))
        .isEqualTo(objectMapper.readTree(EXAMPLE_SUMMARY));
    JsonNode oldSummaryPayload = getReport(member, oldSession).get("summaryPayload");
    assertThat(oldSummaryPayload.has("byMetricType")).isTrue();
    assertThat(oldSummaryPayload.has("problemMeasureCount")).isFalse();
  }

  /** AT-15: range display numbers stay the same after another version becomes active. */
  @Test
  void rangeDisplayNumbersSurviveNewVersion() throws Exception {
    Music music = publishedMusic("12", "13", "20");
    Account member = music.member();
    Map<String, Object> range =
        Map.of(
            "mode",
            "MEASURES",
            "startMeasureId",
            music.measureIds().get(0).toString(),
            "endMeasureId",
            music.measureIds().get(2).toString(),
            "loop",
            false);
    UUID sessionId = Ids.next();

    assertRange(createSessionWithRange(member, music, sessionId, range, START), range);
    assertRange(getJson(member, "/api/v1/practice-sessions/" + sessionId), range);
    assertRange(listSessions(member).get(sessionId), range);
    assertRange(
        practice.endSession(member, sessionId, START.plusSeconds(600)).get("session"), range);

    UUID newVersionId = activateNewVersion(music);
    assertThat(scoreVersions.findById(music.versionId()).orElseThrow().getVersionStatus())
        .isEqualTo(VersionStatus.SUPERSEDED);
    assertThat(scoreVersions.findById(newVersionId).orElseThrow().isActive()).isTrue();

    assertRange(listSessions(member).get(sessionId), range);
  }

  /** AT-16: a range that cannot be resolved is accepted and has null display numbers. */
  @Test
  void unresolvableRangeIsNull() throws Exception {
    Music music = publishedMusic("1", "2");
    Account member = music.member();
    String start = music.measureIds().get(0).toString();
    String end = music.measureIds().get(1).toString();
    List<Map<String, Object>> ranges =
        List.of(
            Map.of("fromMeasure", 1, "toMeasure", 8),
            Map.of("startMeasureId", "abc", "endMeasureId", end),
            Map.of("startMeasureId", music.otherPartMeasureId().toString(), "endMeasureId", end),
            Map.of("startMeasureId", start),
            Map.of("startMeasureId", 12, "endMeasureId", end));

    // createSessionWithRange asserts 201 for each request.
    List<UUID> sessionIds = new ArrayList<>();
    for (Map<String, Object> range : ranges) {
      UUID sessionId = Ids.next();
      createSessionWithRange(member, music, sessionId, range, START);
      sessionIds.add(sessionId);
    }

    Map<UUID, JsonNode> listed = listSessions(member);

    assertThat(listed).containsOnlyKeys(sessionIds.toArray(UUID[]::new));
    for (int i = 0; i < ranges.size(); i++) {
      JsonNode session = listed.get(sessionIds.get(i));
      assertNullField(session, "rangeDisplayNumbers");
      assertThat(session.get("rangeSnapshot")).isEqualTo(asJson(ranges.get(i)));
    }
  }

  /**
   * Creates an active, ready version whose practised part has one measure per display number, and a
   * second part with a single measure.
   */
  private Music publishedMusic(String... displayNumbers) {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");
    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID groupId = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, groupId, member.userId());

    UUID scoreId = scores.createScore(leader, groupId, "Score");
    UUID partId = scores.createScorePart(leader, scoreId, "1st");
    UUID otherPartId = scores.createScorePart(leader, scoreId, "2nd");
    UUID versionId = versions.createFirstDraft(leader, scoreId);

    List<MeasureSpec> specs = new ArrayList<>();
    for (int i = 0; i < displayNumbers.length; i++) {
      specs.add(measureSpec(partId, "main-", displayNumbers[i], i + 1));
    }
    specs.add(measureSpec(otherPartId, "other-", "1", 1));
    List<UUID> ids =
        recognition.complete(versionId, new Spec(specs)).measures().stream()
            .map(Measure::getId)
            .toList();
    versions.publish(leader, versionId);
    return new Music(
        leader,
        member,
        groupId,
        scoreId,
        versionId,
        partId,
        ids.subList(0, displayNumbers.length),
        ids.getLast());
  }

  /** Element stable keys must be unique in the whole version, so each part has its own prefix. */
  private static MeasureSpec measureSpec(
      UUID partId, String elementKeyPrefix, String displayNumber, int playOrder) {
    return MeasureSpec.of(
        partId,
        "m-" + playOrder,
        displayNumber,
        playOrder,
        ElementSpec.note(
            elementKeyPrefix + playOrder,
            0.0,
            1.0,
            Map.of("pitch", "C4"),
            RecognitionStatus.RECOGNIZED));
  }

  /** Records the two runs whose report matches {@link #EXAMPLE_SUMMARY}. */
  private void recordExampleRuns(Account user, UUID sessionId, List<UUID> measureIds) {
    UUID m1 = measureIds.get(0);
    UUID m2 = measureIds.get(1);
    UUID m3 = measureIds.get(2);
    UUID m4 = measureIds.get(3);
    practice.createRun(
        user,
        sessionId,
        1,
        START.plusSeconds(60),
        START.plusSeconds(300),
        List.of(
            PracticeFixtures.feedback(m1, null, "PITCH", "OUT_OF_RANGE", 0.8),
            PracticeFixtures.feedback(m1, null, "RHYTHM", "MISSED", 0.7),
            PracticeFixtures.feedback(m2, null, "RHYTHM", "MISSED", 0.7)));
    practice.createRun(
        user,
        sessionId,
        2,
        START.plusSeconds(360),
        START.plusSeconds(720),
        List.of(
            PracticeFixtures.feedback(m3, null, "PITCH", "WITHIN", 0.9),
            PracticeFixtures.feedback(m4, null, "PITCH", "OUT_OF_RANGE", 0.8),
            PracticeFixtures.feedback(m3, null, "RHYTHM", "DEFERRED", 0.5)));
  }

  private void createEndedSessionWithRange(Account user, Music music, Instant startedAt) {
    UUID sessionId = Ids.next();
    Map<String, Object> range =
        Map.of(
            "startMeasureId",
            music.measureIds().getFirst().toString(),
            "endMeasureId",
            music.measureIds().getLast().toString());
    createSessionWithRange(user, music, sessionId, range, startedAt);
    recordExampleRuns(user, sessionId, music.measureIds());
    practice.endSession(user, sessionId, START.plusSeconds(1200));
  }

  /** Starts a session with {@code range}, asserting {@code 201}, and returns the response JSON. */
  private JsonNode createSessionWithRange(
      Account user, Music music, UUID sessionId, Map<String, Object> range, Instant startedAt) {
    Map<String, Object> body =
        PracticeFixtures.sessionBody(
            sessionId,
            music.versionId(),
            music.partId(),
            PracticeFixtures.DEFAULT_BPM,
            startedAt.toString());
    body.put("rangeSnapshot", range);
    return perform(
        post("/api/v1/users/" + user.userId() + "/practice-sessions")
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body)),
        user,
        201);
  }

  /** Makes a new version of the score active, superseding the current one. */
  private UUID activateNewVersion(Music music) {
    return new TransactionTemplate(txManager)
        .execute(
            status -> {
              scoreVersions.findById(music.versionId()).orElseThrow().supersede(NOW);
              // Only one version of a score may be active, also between two statements.
              scoreVersions.flush();
              ScoreVersion next =
                  new ScoreVersion(
                      music.scoreId(), music.versionId(), music.leader().userId(), null, NOW);
              next.publish(music.leader().userId(), NOW);
              return scoreVersions.saveAndFlush(next).getId();
            });
  }

  private Map<UUID, JsonNode> listSessions(Account user) {
    JsonNode page =
        getJson(user, "/api/v1/users/" + user.userId() + "/practice-sessions?page=0&size=50");
    Map<UUID, JsonNode> byId = new HashMap<>();
    for (JsonNode session : page.get("content")) {
      byId.put(UUID.fromString(session.get("sessionId").asString()), session);
    }
    assertThat(byId).hasSize(page.get("content").size());
    return byId;
  }

  private JsonNode getReport(Account user, UUID sessionId) {
    return getJson(user, "/api/v1/practice-sessions/" + sessionId + "/practice-report");
  }

  private JsonNode getJson(Account user, String url) {
    return perform(get(url), user, 200);
  }

  private JsonNode perform(
      MockHttpServletRequestBuilder request, Account caller, int expectedStatus) {
    try {
      MockHttpServletResponse response =
          mvc.perform(request.with(bearer(caller.accessToken()))).andReturn().getResponse();
      String content = response.getContentAsString(StandardCharsets.UTF_8);
      assertThat(response.getStatus()).as(content).isEqualTo(expectedStatus);
      return objectMapper.readTree(content);
    } catch (Exception exception) {
      throw new IllegalStateException("Request failed", exception);
    }
  }

  private void assertRange(JsonNode session, Map<String, Object> rangeSnapshot) {
    assertThat(session.get("rangeDisplayNumbers"))
        .isEqualTo(asJson(Map.of("start", "12", "end", "20")));
    assertThat(session.get("rangeSnapshot")).isEqualTo(asJson(rangeSnapshot));
  }

  private static void assertNullField(JsonNode node, String field) {
    assertThat(node.has(field)).as("has %s", field).isTrue();
    assertThat(node.get(field).isNull()).as("%s is null", field).isTrue();
  }

  private JsonNode summaryWithoutAccuracy(int deferred) {
    return objectMapper.readTree(
        """
        {
          "accuracy": null,
          "judgmentCounts": {
            "WITHIN": 0, "OUT_OF_RANGE": 0, "MISSED": 0,
            "DEFERRED": %d, "UNSUPPORTED": 0, "NOT_EVALUATED": 0
          },
          "problemMeasureCount": 0,
          "problemRangeCount": 0
        }
        """
            .formatted(deferred));
  }

  private JsonNode asJson(Map<String, Object> value) {
    return objectMapper.readTree(objectMapper.writeValueAsString(value));
  }

  private record Music(
      Account leader,
      Account member,
      UUID groupId,
      UUID scoreId,
      UUID versionId,
      UUID partId,
      List<UUID> measureIds,
      UUID otherPartMeasureId) {}
}
