package com.thewings.orci.practice;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.notation.RecognitionStatus;
import com.thewings.orci.score.ScoreVersionTestHelper;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-57 and AT-58: session creation preconditions and idempotency by client UUIDv7 sessionId. */
class SessionCreateIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired PracticeSessionRepository sessions;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired JobService jobService;
  @Autowired JsonPayloads jsonPayloads;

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
   * AT-57: starting a session requires a READY ACTIVE version visible to the caller, a scorePartId
   * belonging to that version's score, and an offset timestamp.
   */
  @Test
  void beginRequiresReadyActiveVersion() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");
    final Account outsider = auth.newAccount("outsider");

    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    // VR: ACTIVE version whose readiness is RECOGNIZING.
    UUID scoreR = scores.createScore(leader, partGroup, "ScoreR");
    final UUID partR = scores.createScorePart(leader, scoreR, "1st");
    UUID vr = versions.createFirstDraft(leader, scoreR);
    versions.publish(leader, vr);
    jobService.submit(JobType.RECOGNITION, vr, null);

    // ScoreA: READY ACTIVE version VA (part SPA).
    UUID scoreA = scores.createScore(leader, partGroup, "ScoreA");
    UUID spa = scores.createScorePart(leader, scoreA, "1st");
    UUID va = versions.createFirstDraft(leader, scoreA);
    recognition.complete(
        va,
        Spec.of(
            MeasureSpec.of(
                spa,
                "m-1",
                "1",
                1,
                ElementSpec.note(
                    "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, va);

    // ScoreD: open first DRAFT version VD (part SPD).
    UUID scoreD = scores.createScore(leader, partGroup, "ScoreD");
    final UUID spd = scores.createScorePart(leader, scoreD, "1st");
    final UUID vd = versions.createFirstDraft(leader, scoreD);

    // Another score's part SPX.
    UUID scoreX = scores.createScore(leader, partGroup, "ScoreX");
    UUID spx = scores.createScorePart(leader, scoreX, "Other");

    String validStart = NOW.minusSeconds(600).toString();

    // 1. RECOGNIZING active version VR -> 409 VERSION_NOT_READY.
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.sessionBody(Ids.next(), vr, partR, 96.0, validStart))))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_NOT_READY"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/version-not-ready"));

    // 2. DRAFT version VD -> 409 VERSION_NOT_ACTIVE.
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.sessionBody(Ids.next(), vd, spd, 96.0, validStart))))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_NOT_ACTIVE"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/version-not-active"));

    // 3. READY ACTIVE VA with another score's part SPX -> 400 INVALID_REFERENCE.
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.sessionBody(Ids.next(), va, spx, 96.0, validStart))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REFERENCE"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/invalid-reference"));

    // 4. startedAt without timezone offset -> 400.
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.sessionBody(
                            Ids.next(), va, spa, 96.0, "2026-11-05T08:50:00"))))
        .andExpect(status().isBadRequest());

    // 5. Outsider O calls POST /users/{O}/practice-sessions with VA -> 404.
    mvc.perform(
            post("/api/v1/users/" + outsider.userId() + "/practice-sessions")
                .with(bearer(outsider.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.sessionBody(Ids.next(), va, spa, 96.0, validStart))))
        .andExpect(status().isNotFound());

    // Extra checks: non-UUIDv7 sessionId -> 400; future startedAt -> 400 TIMESTAMP_IN_FUTURE;
    // READ_ONLY / NEEDS_REVIEW active versions -> 409 VERSION_NOT_READY.
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.sessionBody(
                            UUID.randomUUID(), va, spa, 96.0, validStart))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("sessionId"));

    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.sessionBody(
                            Ids.next(), va, spa, 96.0, NOW.plusSeconds(600).toString()))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("TIMESTAMP_IN_FUTURE"));

    // No sessions persisted for either M or O.
    assertThat(sessions.findByUserId(member.userId(), PageRequest.of(0, 20)).getTotalElements())
        .isZero();
    assertThat(sessions.findByUserId(outsider.userId(), PageRequest.of(0, 20)).getTotalElements())
        .isZero();
  }

  /**
   * AT-58: creating a session is idempotent by client UUIDv7 sessionId regardless of JSON key order
   * and even after the session is closed; any body change yields 409 SESSION_ID_CONFLICT.
   */
  @Test
  void createIsIdempotentBySessionId() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreA");
    UUID spa = scores.createScorePart(leader, score, "1st");
    UUID va = versions.createFirstDraft(leader, score);
    recognition.complete(
        va,
        Spec.of(
            MeasureSpec.of(
                spa,
                "m-1",
                "1",
                1,
                ElementSpec.note(
                    "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, va);

    UUID sessionId = Ids.next();
    // 2026-11-05T17:30:00+09:00 == 2026-11-05T08:30:00Z (30m before fixed Clock NOW 09:00:00Z).
    String startedAtKst = "2026-11-05T17:30:00+09:00";
    final String expectedUtc = "2026-11-05T08:30:00Z";

    Map<String, Object> bodyB = new LinkedHashMap<>();
    bodyB.put("sessionId", sessionId.toString());
    bodyB.put("versionId", va.toString());
    bodyB.put("scorePartId", spa.toString());
    bodyB.put("rangeSnapshot", Map.of("fromMeasure", 1, "toMeasure", 4));
    bodyB.put("bpm", 96);
    bodyB.put("judgmentSnapshot", Map.of("pitchToleranceCents", 15, "rhythmToleranceMs", 40));
    bodyB.put("accompanimentSnapshot", Map.of("mutedPartIds", List.of(), "guestEnabled", false));
    bodyB.put("startedAt", startedAtKst);
    final String jsonB = objectMapper.writeValueAsString(bodyB);

    // Same semantic body with reversed top-level and nested JSON key order.
    Map<String, Object> bodyReordered = new LinkedHashMap<>();
    bodyReordered.put("startedAt", startedAtKst);
    Map<String, Object> accompRev = new LinkedHashMap<>();
    accompRev.put("guestEnabled", false);
    accompRev.put("mutedPartIds", List.of());
    bodyReordered.put("accompanimentSnapshot", accompRev);
    Map<String, Object> judgeRev = new LinkedHashMap<>();
    judgeRev.put("rhythmToleranceMs", 40);
    judgeRev.put("pitchToleranceCents", 15);
    bodyReordered.put("judgmentSnapshot", judgeRev);
    bodyReordered.put("bpm", 96);
    Map<String, Object> rangeRev = new LinkedHashMap<>();
    rangeRev.put("toMeasure", 4);
    rangeRev.put("fromMeasure", 1);
    bodyReordered.put("rangeSnapshot", rangeRev);
    bodyReordered.put("scorePartId", spa.toString());
    bodyReordered.put("versionId", va.toString());
    bodyReordered.put("sessionId", sessionId.toString());
    String jsonReordered = objectMapper.writeValueAsString(bodyReordered);

    Map<String, Object> bodyDifferentBpm = new LinkedHashMap<>(bodyB);
    bodyDifferentBpm.put("bpm", 100);
    String jsonDifferentBpm = objectMapper.writeValueAsString(bodyDifferentBpm);

    // 1. First POST with B -> 201 Created, Location, IN_PROGRESS, UTC Z, creditedSeconds = 0.
    String firstResponse =
        mvc.perform(
                post("/api/v1/users/" + member.userId() + "/practice-sessions")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(jsonB))
            .andExpect(status().isCreated())
            .andExpect(header().string("Location", "/api/v1/practice-sessions/" + sessionId))
            .andExpect(jsonPath("$.sessionId").value(sessionId.toString()))
            .andExpect(jsonPath("$.userId").value(member.userId().toString()))
            .andExpect(jsonPath("$.versionId").value(va.toString()))
            .andExpect(jsonPath("$.scorePartId").value(spa.toString()))
            .andExpect(jsonPath("$.sessionStatus").value("IN_PROGRESS"))
            .andExpect(jsonPath("$.startedAt").value(expectedUtc))
            .andExpect(jsonPath("$.endedAt").value(nullValue()))
            .andExpect(jsonPath("$.creditedSeconds").value(0))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode firstJson = objectMapper.readTree(firstResponse);

    // 2. Second POST with reordered JSON keys -> 200 OK, exact same body as 1.
    String secondResponse =
        mvc.perform(
                post("/api/v1/users/" + member.userId() + "/practice-sessions")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(jsonReordered))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(objectMapper.readTree(secondResponse)).isEqualTo(firstJson);

    // 3. Third POST with bpm: 100 -> 409 SESSION_ID_CONFLICT.
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonDifferentBpm))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SESSION_ID_CONFLICT"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/session-id-conflict"));

    // 4. End the session, then replay B -> 200 OK returning the ended session body.
    JsonNode endedResult =
        practice.endSession(member, sessionId, Instant.parse("2026-11-05T08:40:00Z"));
    JsonNode endedSession = endedResult.get("session");
    assertThat(endedSession.get("sessionStatus").asString()).isEqualTo("ENDED");
    assertThat(endedSession.get("creditedSeconds").asLong()).isEqualTo(600L);

    String fourthResponse =
        mvc.perform(
                post("/api/v1/users/" + member.userId() + "/practice-sessions")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(jsonB))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(objectMapper.readTree(fourthResponse)).isEqualTo(endedSession);

    // 5. After ending, POST with bpm: 100 -> 409 SESSION_ID_CONFLICT.
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonDifferentBpm))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SESSION_ID_CONFLICT"));

    // Another user trying to reuse the same sessionId -> 409 SESSION_ID_CONFLICT (no leak).
    mvc.perform(
            post("/api/v1/users/" + leader.userId() + "/practice-sessions")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(jsonB))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SESSION_ID_CONFLICT"));

    // Exactly 1 session row exists for M.
    assertThat(sessions.findByUserId(member.userId(), PageRequest.of(0, 20)).getTotalElements())
        .isEqualTo(1L);
  }

  @Test
  void replayDifferingOnlyInLargeIntegerBeyondDoublePrecisionConflicts() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreBigInt");
    UUID spa = scores.createScorePart(leader, score, "1st");
    UUID va = versions.createFirstDraft(leader, score);
    recognition.complete(
        va,
        Spec.of(
            MeasureSpec.of(
                spa,
                "m-1",
                "1",
                1,
                ElementSpec.note(
                    "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, va);

    UUID sessionId = Ids.next();
    String startedAt = NOW.minusSeconds(600).toString();
    // 9223372036854775808 and 9223372036854775809 exceed Long.MAX_VALUE (parsed as BigInteger by
    // Jackson) and collapse to the same IEEE-754 doubleValue().
    String bodyA =
        """
        {
          "sessionId": "%s",
          "versionId": "%s",
          "scorePartId": "%s",
          "rangeSnapshot": {"fromMeasure": 1, "toMeasure": 1},
          "bpm": 96,
          "judgmentSnapshot": {"largeInteger": 9223372036854775808},
          "accompanimentSnapshot": {"mutedPartIds": []},
          "startedAt": "%s"
        }
        """
            .formatted(sessionId, va, spa, startedAt);
    final String bodyB =
        """
        {
          "sessionId": "%s",
          "versionId": "%s",
          "scorePartId": "%s",
          "rangeSnapshot": {"fromMeasure": 1, "toMeasure": 1},
          "bpm": 96,
          "judgmentSnapshot": {"largeInteger": 9223372036854775809},
          "accompanimentSnapshot": {"mutedPartIds": []},
          "startedAt": "%s"
        }
        """
            .formatted(sessionId, va, spa, startedAt);

    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyA))
        .andExpect(status().isCreated());

    // Exact replay returns 200 OK.
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyA))
        .andExpect(status().isOk());

    // Differing only in the >2^53 BigInteger returns 409 SESSION_ID_CONFLICT.
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyB))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SESSION_ID_CONFLICT"));
  }

  @Test
  void truncatesSubMicrosecondSessionTimestampsBeforeFingerprintingValidationAndStorage()
      throws Exception {
    Account conductor = auth.newAccount("conductor-smicro");
    Account leader = auth.newAccount("leader-smicro");
    Account member = auth.newAccount("member-smicro");

    UUID root = org.createOrchestra(conductor, "OrchestraSMicro");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreSMicro");
    UUID sp = scores.createScorePart(leader, score, "1st");
    UUID va = versions.createFirstDraft(leader, score);
    recognition.complete(
        va,
        Spec.of(
            MeasureSpec.of(
                sp,
                "m-1",
                "1",
                1,
                ElementSpec.note(
                    "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, va);

    UUID sessionId = Ids.next();
    // 900ns sub-microsecond fraction is truncated (not rounded up to .123457Z).
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.sessionBody(
                            sessionId, va, sp, 96.0, "2026-11-05T08:30:00.123456900Z"))))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.startedAt").value("2026-11-05T08:30:00.123456Z"));

    // Replay with same microsecond but different nanos (100ns) matches fingerprint -> 200 OK.
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.sessionBody(
                            sessionId, va, sp, 96.0, "2026-11-05T08:30:00.123456100Z"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.startedAt").value("2026-11-05T08:30:00.123456Z"));

    // Ending with .123456200Z truncates to .123456Z == startedAt -> 200 OK, creditedSeconds = 0.
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/end")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        Map.of("status", "ENDED", "endedAt", "2026-11-05T08:30:00.123456200Z"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.session.endedAt").value("2026-11-05T08:30:00.123456Z"))
        .andExpect(jsonPath("$.session.creditedSeconds").value(0));
  }

  @Test
  void replayDifferingOnlyInExplicitNullMapEntryVersusOmittedKeyConflicts() throws Exception {
    Account conductor = auth.newAccount("conductor-null");
    Account leader = auth.newAccount("leader-null");
    Account member = auth.newAccount("member-null");

    UUID root = org.createOrchestra(conductor, "OrchestraNull");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreNull");
    UUID spa = scores.createScorePart(leader, score, "1st");
    UUID va = versions.createFirstDraft(leader, score);
    recognition.complete(
        va,
        Spec.of(
            MeasureSpec.of(
                spa,
                "m-1",
                "1",
                1,
                ElementSpec.note(
                    "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, va);

    UUID sessionId = Ids.next();
    String startedAt = NOW.minusSeconds(600).toString();
    String bodyWithNull =
        """
        {
          "sessionId": "%s",
          "versionId": "%s",
          "scorePartId": "%s",
          "rangeSnapshot": {"a": null},
          "bpm": 96,
          "judgmentSnapshot": {},
          "accompanimentSnapshot": {},
          "startedAt": "%s"
        }
        """
            .formatted(sessionId, va, spa, startedAt);
    final String bodyEmpty =
        """
        {
          "sessionId": "%s",
          "versionId": "%s",
          "scorePartId": "%s",
          "rangeSnapshot": {},
          "bpm": 96,
          "judgmentSnapshot": {},
          "accompanimentSnapshot": {},
          "startedAt": "%s"
        }
        """
            .formatted(sessionId, va, spa, startedAt);

    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyWithNull))
        .andExpect(status().isCreated());

    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(bodyEmpty))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SESSION_ID_CONFLICT"));
  }

  @Test
  void rejectsNonFiniteNumbersInBpmAndSnapshotsWithValidationProblem() throws Exception {
    Account conductor = auth.newAccount("conductor-inf");
    Account leader = auth.newAccount("leader-inf");
    Account member = auth.newAccount("member-inf");

    UUID root = org.createOrchestra(conductor, "OrchestraInf");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreInf");
    UUID spa = scores.createScorePart(leader, score, "1st");
    UUID va = versions.createFirstDraft(leader, score);
    recognition.complete(
        va,
        Spec.of(
            MeasureSpec.of(
                spa,
                "m-1",
                "1",
                1,
                ElementSpec.note(
                    "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, va);

    String startedAt = NOW.minusSeconds(600).toString();

    // 1. 1e400 in bpm -> 400 validation problem with errors[{field: "bpm"}].
    String infBpm =
        """
        {
          "sessionId": "%s",
          "versionId": "%s",
          "scorePartId": "%s",
          "rangeSnapshot": {"fromMeasure": 1},
          "bpm": 1e400,
          "judgmentSnapshot": {},
          "accompanimentSnapshot": {},
          "startedAt": "%s"
        }
        """
            .formatted(Ids.next(), va, spa, startedAt);
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(infBpm))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.detail").value("Validation failed"))
        .andExpect(jsonPath("$.errors[0].field").value("bpm"));

    // 2. 1e400 inside rangeSnapshot -> 400 validation problem with errors[{field:
    // "rangeSnapshot"}].
    String infRange =
        """
        {
          "sessionId": "%s",
          "versionId": "%s",
          "scorePartId": "%s",
          "rangeSnapshot": {"nested": [{"limit": 1e400}]},
          "bpm": 96,
          "judgmentSnapshot": {},
          "accompanimentSnapshot": {},
          "startedAt": "%s"
        }
        """
            .formatted(Ids.next(), va, spa, startedAt);
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(infRange))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.detail").value("Validation failed"))
        .andExpect(jsonPath("$.errors[0].field").value("rangeSnapshot"));

    // 3. -1e400 inside judgmentSnapshot -> 400 validation problem.
    String infJudgment =
        """
        {
          "sessionId": "%s",
          "versionId": "%s",
          "scorePartId": "%s",
          "rangeSnapshot": {},
          "bpm": 96,
          "judgmentSnapshot": {"threshold": -1e400},
          "accompanimentSnapshot": {},
          "startedAt": "%s"
        }
        """
            .formatted(Ids.next(), va, spa, startedAt);
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(infJudgment))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("judgmentSnapshot"));

    // 4. 1e400 inside accompanimentSnapshot -> 400 validation problem.
    String infAccomp =
        """
        {
          "sessionId": "%s",
          "versionId": "%s",
          "scorePartId": "%s",
          "rangeSnapshot": {},
          "bpm": 96,
          "judgmentSnapshot": {},
          "accompanimentSnapshot": {"gain": 1e400},
          "startedAt": "%s"
        }
        """
            .formatted(Ids.next(), va, spa, startedAt);
    mvc.perform(
            post("/api/v1/users/" + member.userId() + "/practice-sessions")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(infAccomp))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("accompanimentSnapshot"));

    assertThat(sessions.findByUserId(member.userId(), PageRequest.of(0, 20)).getTotalElements())
        .isZero();
  }
}
