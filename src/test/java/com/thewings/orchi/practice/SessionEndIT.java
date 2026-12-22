package com.thewings.orchi.practice;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.json.JsonPayloads;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.notation.MeasureRepository;
import com.thewings.orchi.notation.MusicElementRepository;
import com.thewings.orchi.notation.RecognitionStatus;
import com.thewings.orchi.score.ScoreVersionTestHelper;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.PracticeFixtures;
import com.thewings.orchi.support.RecognitionFixtures;
import com.thewings.orchi.support.RecognitionFixtures.ElementSpec;
import com.thewings.orchi.support.RecognitionFixtures.MeasureSpec;
import com.thewings.orchi.support.RecognitionFixtures.Result;
import com.thewings.orchi.support.RecognitionFixtures.Spec;
import com.thewings.orchi.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-60: session end credits practice seconds, generates SG9 v1 report, and is idempotent. */
class SessionEndIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcTemplate jdbc;
  @Autowired PracticeReportRepository reports;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired JobService jobService;
  @Autowired JsonPayloads jsonPayloads;
  @Autowired PracticeSessionService sessionService;
  @Autowired PracticeSessionRepository sessions;
  @Autowired PracticeReportGenerator reportGenerator;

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

  /**
   * AT-60: verifies ENDED with runs (credits full span + generates SG9 v1 report), idempotent retry
   * returning identical body with 1 report row, ENDED with 0 runs (report: null, GET report 404),
   * ABORTED with 1 run (credits up to last run end + generates report), and ENDED without endedAt
   * rejected with 400 leaving S4 IN_PROGRESS.
   */
  @Test
  void endCreditsSecondsAndGeneratesReport() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreA");
    UUID sp = scores.createScorePart(leader, score, "1st");
    UUID va = versions.createFirstDraft(leader, score);
    Result rec =
        recognition.complete(
            va,
            Spec.of(
                MeasureSpec.of(
                    sp,
                    "m-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    sp,
                    "m-2",
                    "2",
                    2,
                    ElementSpec.note(
                        "e-2", 0.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    sp,
                    "m-3",
                    "3",
                    3,
                    ElementSpec.note(
                        "e-3", 0.0, 1.0, Map.of("pitch", "E4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    sp,
                    "m-4",
                    "4",
                    4,
                    ElementSpec.note(
                        "e-4", 0.0, 1.0, Map.of("pitch", "F4"), RecognitionStatus.RECOGNIZED))));
    UUID m1 = rec.measures().get(0).getId();
    UUID m2 = rec.measures().get(1).getId();
    UUID m3 = rec.measures().get(2).getId();
    final UUID m4 = rec.measures().get(3).getId();
    versions.publish(leader, va);

    // Base start time: 30m before fixed Clock NOW (2026-11-05T08:30:00Z).
    Instant start = NOW.minusSeconds(1800);

    // S1: 2 runs (start+1m..+5m, start+6m..+12m), feedbacks with OUT_OF_RANGE on m1, MISSED on m2,
    // WITHIN on m3, m4 unevaluated.
    UUID s1 = practice.createSession(member, va, sp, start);
    practice.createRun(
        member,
        s1,
        1,
        start.plusSeconds(60),
        start.plusSeconds(300),
        List.of(
            PracticeFixtures.feedback(m1, null, "PITCH", "OUT_OF_RANGE", 0.80),
            PracticeFixtures.feedback(m2, null, "RHYTHM", "MISSED", 0.70)));
    practice.createRun(
        member,
        s1,
        2,
        start.plusSeconds(360),
        start.plusSeconds(720),
        List.of(PracticeFixtures.feedback(m3, null, "PITCH", "WITHIN", 0.90)));

    // S2: 0 runs.
    final UUID s2 = practice.createSession(member, va, sp, start);

    // S3: 1 run (start+1m..+5m).
    UUID s3 = practice.createSession(member, va, sp, start);
    practice.createRun(
        member,
        s3,
        1,
        start.plusSeconds(60),
        start.plusSeconds(300),
        List.of(PracticeFixtures.feedback(m1, null, "PITCH", "WITHIN", 0.95)));

    // S4: 0 runs, will test missing endedAt validation failure.
    UUID s4 = practice.createSession(member, va, sp, start);
    JsonNode s4Before =
        objectMapper.readTree(
            mvc.perform(get("/api/v1/practice-sessions/" + s4).with(bearer(member.accessToken())))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));

    // Guard check: ending S1 earlier than latest run end (start+12m) -> 400 TIMESTAMP_ORDER.
    mvc.perform(
            post("/api/v1/practice-sessions/" + s1 + "/end")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        Map.of("status", "ENDED", "endedAt", start.plusSeconds(600).toString()))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("TIMESTAMP_ORDER"));

    // 1. End S1 at start+20m -> 200, ENDED, creditedSeconds: 1200, SG9 v1 report present.
    String s1EndBody =
        objectMapper.writeValueAsString(
            Map.of("status", "ENDED", "endedAt", start.plusSeconds(1200).toString()));
    String s1FirstResponse =
        mvc.perform(
                post("/api/v1/practice-sessions/" + s1 + "/end")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(s1EndBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.session.sessionStatus").value("ENDED"))
            .andExpect(jsonPath("$.session.creditedSeconds").value(1200))
            .andExpect(jsonPath("$.session.endedAt").value(start.plusSeconds(1200).toString()))
            .andExpect(jsonPath("$.report.reportId").isNotEmpty())
            .andExpect(jsonPath("$.report.sessionId").value(s1.toString()))
            .andExpect(jsonPath("$.report.coveragePayload.schemaVersion").value(1))
            .andExpect(jsonPath("$.report.coveragePayload.evaluatedMeasureIds.length()").value(3))
            .andExpect(
                jsonPath("$.report.coveragePayload.unevaluatedMeasureIds[0]").value(m4.toString()))
            .andExpect(jsonPath("$.report.summaryPayload.schemaVersion").value(1))
            .andExpect(jsonPath("$.report.summaryPayload.byMetricType.PITCH.OUT_OF_RANGE").value(1))
            .andExpect(jsonPath("$.report.summaryPayload.byMetricType.PITCH.WITHIN").value(1))
            .andExpect(jsonPath("$.report.summaryPayload.byMetricType.RHYTHM.MISSED").value(1))
            .andExpect(jsonPath("$.report.summaryPayload.averageConfidence", closeTo(0.8, 1e-9)))
            .andExpect(jsonPath("$.report.problemRanges.schemaVersion").value(1))
            .andExpect(jsonPath("$.report.problemRanges.ranges.length()").value(1))
            .andExpect(
                jsonPath("$.report.problemRanges.ranges[0].fromMeasureId").value(m1.toString()))
            .andExpect(
                jsonPath("$.report.problemRanges.ranges[0].toMeasureId").value(m2.toString()))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode s1FirstJson = objectMapper.readTree(s1FirstResponse);

    // 2. Retry same end request on S1 -> 200, exact same body, still 1 report row.
    String s1SecondResponse =
        mvc.perform(
                post("/api/v1/practice-sessions/" + s1 + "/end")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(s1EndBody))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(objectMapper.readTree(s1SecondResponse)).isEqualTo(s1FirstJson);
    assertThat(reports.findBySessionId(s1)).isPresent();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM practice_report WHERE session_id = ?", Long.class, s1))
        .isEqualTo(1L);

    // 3. End S2 (0 runs) at start+10m -> 200, creditedSeconds: 600, report: null.
    mvc.perform(
            post("/api/v1/practice-sessions/" + s2 + "/end")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        Map.of("status", "ENDED", "endedAt", start.plusSeconds(600).toString()))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.session.sessionStatus").value("ENDED"))
        .andExpect(jsonPath("$.session.creditedSeconds").value(600))
        .andExpect(jsonPath("$.report").value(nullValue()));
    assertThat(reports.findBySessionId(s2)).isEmpty();

    // 4. Abort S3 (1 run start+1m..+5m) -> 200, ABORTED, endedAt = start+5m, creditedSeconds = 300,
    // report present.
    mvc.perform(
            post("/api/v1/practice-sessions/" + s3 + "/end")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ABORTED\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.session.sessionStatus").value("ABORTED"))
        .andExpect(jsonPath("$.session.endedAt").value(start.plusSeconds(300).toString()))
        .andExpect(jsonPath("$.session.creditedSeconds").value(300))
        .andExpect(jsonPath("$.report.reportId").isNotEmpty())
        .andExpect(jsonPath("$.report.coveragePayload.schemaVersion").value(1))
        .andExpect(jsonPath("$.report.summaryPayload.schemaVersion").value(1))
        .andExpect(jsonPath("$.report.problemRanges.schemaVersion").value(1))
        .andExpect(jsonPath("$.report.problemRanges.ranges.length()").value(0));

    // 5. S4 with {"status":"ENDED"} (missing endedAt) -> 400; S4 full state remains IN_PROGRESS.
    mvc.perform(
            post("/api/v1/practice-sessions/" + s4 + "/end")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ENDED\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("endedAt"));
    JsonNode s4After =
        objectMapper.readTree(
            mvc.perform(get("/api/v1/practice-sessions/" + s4).with(bearer(member.accessToken())))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    assertThat(s4After).isEqualTo(s4Before);

    // 6. GET practice-report for S1 -> 200 (matches report from 1); for S2 -> 404.
    String s1ReportGet =
        mvc.perform(
                get("/api/v1/practice-sessions/" + s1 + "/practice-report")
                    .with(bearer(member.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(objectMapper.readTree(s1ReportGet)).isEqualTo(s1FirstJson.get("report"));

    mvc.perform(
            get("/api/v1/practice-sessions/" + s2 + "/practice-report")
                .with(bearer(member.accessToken())))
        .andExpect(status().isNotFound());

    // Extra: abortStaleSession closes S4 (0 runs) with creditedSeconds = 0 and no report.
    assertThat(sessionService.abortStaleSession(s4)).isTrue();
    assertThat(sessionService.abortStaleSession(s4)).isFalse();
    mvc.perform(get("/api/v1/practice-sessions/" + s4).with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessionStatus").value("ABORTED"))
        .andExpect(jsonPath("$.endedAt").value(nullValue()))
        .andExpect(jsonPath("$.creditedSeconds").value(0));
  }

  @Test
  void problemRangesGroupContiguousProblemMeasuresAndLockSessionRow() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreMultiRange");
    UUID sp = scores.createScorePart(leader, score, "1st");
    UUID va = versions.createFirstDraft(leader, score);
    Result rec =
        recognition.complete(
            va,
            Spec.of(
                MeasureSpec.of(
                    sp,
                    "m-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    sp,
                    "m-2",
                    "2",
                    2,
                    ElementSpec.note(
                        "e-2", 0.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    sp,
                    "m-3",
                    "3",
                    3,
                    ElementSpec.note(
                        "e-3", 0.0, 1.0, Map.of("pitch", "E4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    sp,
                    "m-4",
                    "4",
                    4,
                    ElementSpec.note(
                        "e-4", 0.0, 1.0, Map.of("pitch", "F4"), RecognitionStatus.RECOGNIZED))));
    UUID m1 = rec.measures().get(0).getId();
    UUID m2 = rec.measures().get(1).getId();
    UUID m3 = rec.measures().get(2).getId();
    UUID m4 = rec.measures().get(3).getId();
    versions.publish(leader, va);

    Instant start = NOW.minusSeconds(1800);
    UUID sessionId = practice.createSession(member, va, sp, start);

    // Run creation acquires FOR UPDATE on practice_session (Contract C5).
    List<String> runSql =
        SqlCapture.capture(
            () ->
                practice.createRun(
                    member,
                    sessionId,
                    1,
                    start.plusSeconds(60),
                    start.plusSeconds(300),
                    List.of(
                        PracticeFixtures.feedback(m1, null, "PITCH", "OUT_OF_RANGE", 0.75),
                        PracticeFixtures.feedback(m2, null, "PITCH", "MISSED", 0.50),
                        PracticeFixtures.feedback(m3, null, "PITCH", "WITHIN", 1.0),
                        PracticeFixtures.feedback(m4, null, "RHYTHM", "OUT_OF_RANGE", 0.75))));
    assertThat(runSql)
        .anyMatch(
            sql ->
                sql.toLowerCase(Locale.ROOT).contains("practice_session")
                    && sql.toLowerCase(Locale.ROOT).contains("for no key update"));

    // Session end also acquires FOR [NO KEY] UPDATE on practice_session and emits two ranges:
    // [m1..m2] and [m4..m4].
    List<String> endSql =
        SqlCapture.capture(() -> practice.endSession(member, sessionId, start.plusSeconds(600)));
    assertThat(endSql)
        .anyMatch(
            sql ->
                sql.toLowerCase(Locale.ROOT).contains("practice_session")
                    && sql.toLowerCase(Locale.ROOT).contains("for no key update"));

    mvc.perform(
            get("/api/v1/practice-sessions/" + sessionId + "/practice-report")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.problemRanges.schemaVersion").value(1))
        .andExpect(jsonPath("$.problemRanges.ranges.length()").value(2))
        .andExpect(jsonPath("$.problemRanges.ranges[0].fromMeasureId").value(m1.toString()))
        .andExpect(jsonPath("$.problemRanges.ranges[0].toMeasureId").value(m2.toString()))
        .andExpect(jsonPath("$.problemRanges.ranges[1].fromMeasureId").value(m4.toString()))
        .andExpect(jsonPath("$.problemRanges.ranges[1].toMeasureId").value(m4.toString()));
  }

  @Test
  void reportCoverageAndProblemRangesStayScopedToSessionPartAcrossSharedPlayOrders()
      throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreTwoParts");
    UUID part1 = scores.createScorePart(leader, score, "1st");
    UUID part2 = scores.createScorePart(leader, score, "2nd");
    UUID va = versions.createFirstDraft(leader, score);
    Result rec =
        recognition.complete(
            va,
            Spec.of(
                MeasureSpec.of(
                    part1,
                    "p1-m1",
                    "1",
                    1,
                    ElementSpec.note(
                        "p1-e1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    part1,
                    "p1-m2",
                    "2",
                    2,
                    ElementSpec.note(
                        "p1-e2", 0.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    part1,
                    "p1-m3",
                    "3",
                    3,
                    ElementSpec.note(
                        "p1-e3", 0.0, 1.0, Map.of("pitch", "E4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    part2,
                    "p2-m1",
                    "1",
                    1,
                    ElementSpec.note(
                        "p2-e1", 0.0, 1.0, Map.of("pitch", "G4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    part2,
                    "p2-m2",
                    "2",
                    2,
                    ElementSpec.note(
                        "p2-e2", 0.0, 1.0, Map.of("pitch", "A4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    part2,
                    "p2-m3",
                    "3",
                    3,
                    ElementSpec.note(
                        "p2-e3", 0.0, 1.0, Map.of("pitch", "B4"), RecognitionStatus.RECOGNIZED))));
    UUID p1m1 = rec.measures().get(0).getId();
    UUID p1m2 = rec.measures().get(1).getId();
    final UUID p1m3 = rec.measures().get(2).getId();
    final UUID p2m1 = rec.measures().get(3).getId();
    versions.publish(leader, va);

    Instant start = NOW.minusSeconds(1800);
    UUID sessionId = practice.createSession(member, va, part1, start);
    practice.createRun(
        member,
        sessionId,
        1,
        start.plusSeconds(60),
        start.plusSeconds(300),
        List.of(
            PracticeFixtures.feedback(p1m1, null, "PITCH", "OUT_OF_RANGE", 0.80),
            PracticeFixtures.feedback(p1m2, null, "PITCH", "MISSED", 0.70)));
    practice.endSession(member, sessionId, start.plusSeconds(600));

    // Only part1's measures appear in coverage (2 evaluated, 1 unevaluated), and [p1m1..p1m2]
    // forms a single contiguous problem range unaffected by part2's measures at playOrder 1..3.
    mvc.perform(
            get("/api/v1/practice-sessions/" + sessionId + "/practice-report")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.coveragePayload.evaluatedMeasureIds.length()").value(2))
        .andExpect(jsonPath("$.coveragePayload.evaluatedMeasureIds[0]").value(p1m1.toString()))
        .andExpect(jsonPath("$.coveragePayload.evaluatedMeasureIds[1]").value(p1m2.toString()))
        .andExpect(jsonPath("$.coveragePayload.unevaluatedMeasureIds.length()").value(1))
        .andExpect(jsonPath("$.coveragePayload.unevaluatedMeasureIds[0]").value(p1m3.toString()))
        .andExpect(jsonPath("$.problemRanges.ranges.length()").value(1))
        .andExpect(jsonPath("$.problemRanges.ranges[0].fromMeasureId").value(p1m1.toString()))
        .andExpect(jsonPath("$.problemRanges.ranges[0].toMeasureId").value(p1m2.toString()));

    // Direct generator defense-in-depth: even if feedback from another part is supplied, coverage
    // and problemRanges ignore it and stay strictly scoped to the session's part.
    PracticeSession stored = sessions.findById(sessionId).orElseThrow();
    PracticeReport directReport =
        reportGenerator.generate(
            stored,
            List.of(
                new ComprehensiveFeedback(
                    Ids.next(),
                    p1m1,
                    null,
                    "PITCH",
                    "{}",
                    "{}",
                    JudgmentStatus.OUT_OF_RANGE,
                    0.8,
                    "v1"),
                new ComprehensiveFeedback(
                    Ids.next(), p2m1, null, "PITCH", "{}", "{}", JudgmentStatus.WITHIN, 0.9, "v1"),
                new ComprehensiveFeedback(
                    Ids.next(),
                    p1m2,
                    null,
                    "PITCH",
                    "{}",
                    "{}",
                    JudgmentStatus.MISSED,
                    0.7,
                    "v1")));
    Map<String, Object> directCoverage = jsonPayloads.read(directReport.getCoveragePayload());
    Map<String, Object> directProblems = jsonPayloads.read(directReport.getProblemRanges());
    assertThat(directCoverage.get("evaluatedMeasureIds"))
        .isEqualTo(List.of(p1m1.toString(), p1m2.toString()));
    assertThat(directCoverage.get("unevaluatedMeasureIds")).isEqualTo(List.of(p1m3.toString()));
    assertThat(directProblems.get("ranges"))
        .isEqualTo(
            List.of(Map.of("fromMeasureId", p1m1.toString(), "toMeasureId", p1m2.toString())));
  }
}
