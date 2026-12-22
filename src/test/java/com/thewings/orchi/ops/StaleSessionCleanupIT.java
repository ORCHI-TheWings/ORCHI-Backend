package com.thewings.orchi.ops;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.json.JsonPayloads;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.notation.Measure;
import com.thewings.orchi.notation.MeasureRepository;
import com.thewings.orchi.notation.MusicElement;
import com.thewings.orchi.notation.MusicElementRepository;
import com.thewings.orchi.notation.RecognitionStatus;
import com.thewings.orchi.practice.PracticeReportRepository;
import com.thewings.orchi.practice.PracticeSession;
import com.thewings.orchi.practice.PracticeSessionRepository;
import com.thewings.orchi.practice.SessionStatus;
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
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** AT-63: stale {@code IN_PROGRESS} sessions older than 12 hours are aborted by the ops job. */
@TestPropertySource(properties = "orchi.ops.scheduling-enabled=false")
class StaleSessionCleanupIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired JobService jobService;
  @Autowired JsonPayloads jsonPayloads;
  @Autowired PracticeSessionRepository sessions;
  @Autowired PracticeReportRepository reports;
  @Autowired DataSource dataSource;
  @Autowired StaleSessionCleanupJob staleSessionCleanupJob;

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
   * AT-63: A (T-13h, 1 run +1m..+5m) becomes ABORTED with endedAt=run end, creditedSeconds=300 and
   * 1 report; B (T-13h, 0 runs) becomes ABORTED with creditedSeconds=0 and no report; C (T-11h)
   * stays IN_PROGRESS unchanged; saving a new run to A returns 409 SESSION_CLOSED.
   */
  @Test
  void closesSessionsOlderThanTwelveHours() throws Exception {
    Account leader = auth.newAccount("stale-leader");
    Account member = auth.newAccount("stale-member");
    UUID groupId = org.createOrchestra(leader, "StaleOrch");
    org.addMember(leader, groupId, member.userId());

    UUID scoreId = scores.createScore(leader, groupId, "StaleScore");
    UUID partId = scores.createScorePart(leader, scoreId, "Violin 1");
    UUID versionId = versions.createFirstDraft(leader, scoreId);
    Result loaded =
        recognition.complete(
            versionId,
            Spec.of(
                MeasureSpec.of(
                    partId,
                    "m-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, versionId);

    Measure measure = loaded.measures().get(0);
    MusicElement element = loaded.elements().get(0);

    Instant startA = NOW.minus(Duration.ofHours(13));
    Instant runAStart = startA.plus(Duration.ofMinutes(1));
    Instant runAEnd = startA.plus(Duration.ofMinutes(5));
    Instant startB = NOW.minus(Duration.ofHours(13));
    Instant startC = NOW.minus(Duration.ofHours(11));

    UUID sessionAId = practice.createSession(member, versionId, partId, startA);
    practice.createRun(
        member,
        sessionAId,
        1,
        runAStart,
        runAEnd,
        List.of(
            PracticeFixtures.feedback(measure.getId(), element.getId(), "PITCH", "WITHIN", 0.9)));
    UUID sessionBId = practice.createSession(member, versionId, partId, startB);
    UUID sessionCId = practice.createSession(member, versionId, partId, startC);

    PracticeSession beforeC = sessions.findById(sessionCId).orElseThrow();

    int closed = staleSessionCleanupJob.runOnce();
    assertThat(closed).isGreaterThanOrEqualTo(2);

    // Session A: ABORTED, endedAt = runAEnd, creditedSeconds = 300, report generated.
    PracticeSession afterA = sessions.findById(sessionAId).orElseThrow();
    assertThat(afterA.getSessionStatus()).isEqualTo(SessionStatus.ABORTED);
    assertThat(afterA.getEndedAt()).isEqualTo(runAEnd);
    assertThat(afterA.getCreditedSeconds()).isEqualTo(300L);
    assertThat(reports.findBySessionId(sessionAId)).isPresent();
    mvc.perform(
            get("/api/v1/practice-sessions/" + sessionAId + "/practice-report")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessionId").value(sessionAId.toString()));

    // Session B: ABORTED, endedAt = null, creditedSeconds = 0, no report.
    PracticeSession afterB = sessions.findById(sessionBId).orElseThrow();
    assertThat(afterB.getSessionStatus()).isEqualTo(SessionStatus.ABORTED);
    assertThat(afterB.getEndedAt()).isNull();
    assertThat(afterB.getCreditedSeconds()).isEqualTo(0L);
    assertThat(reports.findBySessionId(sessionBId)).isEmpty();
    mvc.perform(
            get("/api/v1/practice-sessions/" + sessionBId + "/practice-report")
                .with(bearer(member.accessToken())))
        .andExpect(status().isNotFound());

    // Session C: untouched IN_PROGRESS.
    PracticeSession afterC = sessions.findById(sessionCId).orElseThrow();
    assertThat(afterC.getSessionStatus()).isEqualTo(SessionStatus.IN_PROGRESS);
    assertThat(afterC.getStartedAt()).isEqualTo(beforeC.getStartedAt());
    assertThat(afterC.getEndedAt()).isNull();
    assertThat(afterC.getCreditedSeconds()).isEqualTo(0L);
    assertThat(afterC.getRangeSnapshot()).isEqualTo(beforeC.getRangeSnapshot());
    assertThat(afterC.getBpm()).isEqualTo(beforeC.getBpm());
    assertThat(afterC.getJudgmentSnapshot()).isEqualTo(beforeC.getJudgmentSnapshot());
    assertThat(afterC.getAccompanimentSnapshot()).isEqualTo(beforeC.getAccompanimentSnapshot());
    assertThat(reports.findBySessionId(sessionCId)).isEmpty();

    // New run on closed session A -> 409 SESSION_CLOSED.
    Map<String, Object> lateRunBody =
        PracticeFixtures.runBody(
            2,
            runAEnd.plus(Duration.ofMinutes(1)).toString(),
            runAEnd.plus(Duration.ofMinutes(3)).toString(),
            List.of());
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionAId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(lateRunBody)))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("SESSION_CLOSED"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/session-closed"));

    // Second cleanup pass is idempotent.
    assertThat(staleSessionCleanupJob.runOnce()).isZero();
    assertThat(sessions.findById(sessionCId).orElseThrow().getSessionStatus())
        .isEqualTo(SessionStatus.IN_PROGRESS);
  }

  /**
   * Multi-instance coordination: when another PostgreSQL session holds the stale-session advisory
   * lock, {@code runOnce()} skips without closing sessions and runs normally once released.
   */
  @Test
  void skipsRunWhenAdvisoryLockHeldByAnotherConnection() throws Exception {
    Account leader = auth.newAccount("lock-stale-leader");
    Account member = auth.newAccount("lock-stale-member");
    UUID groupId = org.createOrchestra(leader, "LockStaleOrch");
    org.addMember(leader, groupId, member.userId());

    UUID scoreId = scores.createScore(leader, groupId, "LockStaleScore");
    UUID partId = scores.createScorePart(leader, scoreId, "Viola");
    UUID versionId = versions.createFirstDraft(leader, scoreId);
    recognition.complete(
        versionId,
        Spec.of(
            MeasureSpec.of(
                partId,
                "lm-1",
                "1",
                1,
                ElementSpec.note(
                    "le-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, versionId);

    UUID staleSessionId =
        practice.createSession(member, versionId, partId, NOW.minus(Duration.ofHours(13)));

    try (Connection holder = dataSource.getConnection()) {
      assertThat(advisoryLock(holder, "SELECT pg_try_advisory_lock(?)")).isTrue();
      try {
        assertThat(staleSessionCleanupJob.runOnce()).isZero();
        assertThat(sessions.findById(staleSessionId).orElseThrow().getSessionStatus())
            .isEqualTo(SessionStatus.IN_PROGRESS);
      } finally {
        assertThat(advisoryLock(holder, "SELECT pg_advisory_unlock(?)")).isTrue();
      }
    }

    assertThat(staleSessionCleanupJob.runOnce()).isGreaterThanOrEqualTo(1);
    assertThat(sessions.findById(staleSessionId).orElseThrow().getSessionStatus())
        .isEqualTo(SessionStatus.ABORTED);
  }

  private static boolean advisoryLock(Connection connection, String sql) throws Exception {
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setLong(1, StaleSessionCleanupJob.ADVISORY_LOCK_KEY);
      try (ResultSet rs = statement.executeQuery()) {
        return rs.next() && rs.getBoolean(1);
      }
    }
  }
}
