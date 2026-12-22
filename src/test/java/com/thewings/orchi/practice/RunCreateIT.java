package com.thewings.orchi.practice;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-59: run timestamp rules, reference integrity, idempotency by runNumber, and session closure.
 */
class RunCreateIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired PracticeRunRepository runs;
  @Autowired ComprehensiveFeedbackRepository feedbacks;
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
   * AT-59: validates timestamp ordering and future tolerance, rejects cross-version measure/element
   * references, is idempotent by (sessionId, runNumber), rejects conflicts with 409 RUN_CONFLICT
   * and new runs after session close with 409 SESSION_CLOSED.
   */
  @Test
  void runChecksTimestampsAndIsIdempotent() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    // Version A with measure MA and element EA.
    UUID scoreA = scores.createScore(leader, partGroup, "ScoreA");
    UUID spA = scores.createScorePart(leader, scoreA, "1st");
    UUID va = versions.createFirstDraft(leader, scoreA);
    Result vaResult =
        recognition.complete(
            va,
            Spec.of(
                MeasureSpec.of(
                    spA,
                    "m-a-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-a-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    spA,
                    "m-a-2",
                    "2",
                    2,
                    ElementSpec.note(
                        "e-a-2", 0.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.RECOGNIZED))));
    UUID ma = vaResult.measures().get(0).getId();
    UUID ea = vaResult.elements().get(0).getId();
    final UUID ea2 = vaResult.elements().get(1).getId();
    versions.publish(leader, va);

    // Another version B with measure MB.
    UUID scoreB = scores.createScore(leader, partGroup, "ScoreB");
    UUID spB = scores.createScorePart(leader, scoreB, "1st");
    UUID vb = versions.createFirstDraft(leader, scoreB);
    Result vbResult =
        recognition.complete(
            vb,
            Spec.of(
                MeasureSpec.of(
                    spB,
                    "m-b-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-b-1", 0.0, 1.0, Map.of("pitch", "G4"), RecognitionStatus.RECOGNIZED))));
    final UUID mb = vbResult.measures().get(0).getId();
    versions.publish(leader, vb);

    // Fixed Clock NOW = 2026-11-05T09:00:00Z. Session starts 30m earlier (08:30:00Z).
    Instant sessionStart = NOW.minusSeconds(1800);
    UUID sessionId = practice.createSession(member, va, spA, sessionStart);

    Map<String, Object> fb1 = PracticeFixtures.feedback(ma, ea, "PITCH", "WITHIN", 0.92);
    Map<String, Object> fb2 = PracticeFixtures.feedback(ma, null, "RHYTHM", "OUT_OF_RANGE", 0.80);

    // 1. run.startedAt < session.startedAt (08:29:00Z) -> 400 TIMESTAMP_ORDER.
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.runBody(
                            1,
                            sessionStart.minusSeconds(60).toString(),
                            sessionStart.plusSeconds(300).toString(),
                            List.of(fb1)))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("TIMESTAMP_ORDER"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/timestamp-order"));

    // 2. run.endedAt == run.startedAt -> 400 TIMESTAMP_ORDER.
    Instant t1 = sessionStart.plusSeconds(60);
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.runBody(1, t1.toString(), t1.toString(), List.of(fb1)))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("TIMESTAMP_ORDER"));

    // 3. run.endedAt = NOW + 10m (> 5m tolerance) -> 400 TIMESTAMP_IN_FUTURE.
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.runBody(
                            1, t1.toString(), NOW.plusSeconds(600).toString(), List.of(fb1)))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("TIMESTAMP_IN_FUTURE"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/timestamp-in-future"));

    // 4. feedback measureId = MB (from another version) -> 400 INVALID_REFERENCE.
    Map<String, Object> crossVersionFb =
        PracticeFixtures.feedback(mb, null, "PITCH", "WITHIN", 0.90);
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.runBody(
                            1,
                            t1.toString(),
                            sessionStart.plusSeconds(300).toString(),
                            List.of(crossVersionFb)))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REFERENCE"));

    // Extra reference check: elementId from another measure of the same version -> 400
    // INVALID_REFERENCE.
    Map<String, Object> wrongElementFb =
        PracticeFixtures.feedback(ma, ea2, "PITCH", "WITHIN", 0.90);
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.runBody(
                            1,
                            t1.toString(),
                            sessionStart.plusSeconds(300).toString(),
                            List.of(wrongElementFb)))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REFERENCE"));

    // 5. Valid R1 (runNumber 1, 08:31Z..08:35Z, 2 feedbacks) -> 201 Created, server-generated
    // runId.
    Map<String, Object> r1Body =
        PracticeFixtures.runBody(
            1, t1.toString(), sessionStart.plusSeconds(300).toString(), List.of(fb1, fb2));
    String r1Json = objectMapper.writeValueAsString(r1Body);

    String createdBody =
        mvc.perform(
                post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(r1Json))
            .andExpect(status().isCreated())
            .andExpect(header().exists("Location"))
            .andExpect(jsonPath("$.sessionId").value(sessionId.toString()))
            .andExpect(jsonPath("$.runNumber").value(1))
            .andExpect(jsonPath("$.startedAt").value(t1.toString()))
            .andExpect(jsonPath("$.endedAt").value(sessionStart.plusSeconds(300).toString()))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode createdRun = objectMapper.readTree(createdBody);
    String runId = createdRun.get("runId").asString();
    assertThat(UUID.fromString(runId)).isNotNull();

    // 6. Replay R1 -> 200 OK with the exact same runId and body.
    String replayedBody =
        mvc.perform(
                post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(r1Json))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.runId").value(runId))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(objectMapper.readTree(replayedBody)).isEqualTo(createdRun);

    // 7. R1 with only 1 feedback's confidence changed -> 409 RUN_CONFLICT.
    Map<String, Object> modifiedFb2 = new LinkedHashMap<>(fb2);
    modifiedFb2.put("confidence", 0.55);
    Map<String, Object> conflictingR1 =
        PracticeFixtures.runBody(
            1, t1.toString(), sessionStart.plusSeconds(300).toString(), List.of(fb1, modifiedFb2));
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(conflictingR1)))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("RUN_CONFLICT"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/run-conflict"));

    // 8. End the session, then POST runNumber: 2 -> 409 SESSION_CLOSED.
    practice.endSession(member, sessionId, sessionStart.plusSeconds(600));
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.runBody(
                            2,
                            sessionStart.plusSeconds(360).toString(),
                            sessionStart.plusSeconds(480).toString(),
                            List.of(fb1)))))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("SESSION_CLOSED"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/session-closed"));

    // Replaying already-stored R1 even after session close still returns 200 (idempotency first).
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(r1Json))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.runId").value(runId));

    // 9. GET /practice-runs/{runId}/comprehensive-feedbacks -> array of 2 items; plus run & single
    // feedback reads.
    String feedbacksBody =
        mvc.perform(
                get("/api/v1/practice-runs/" + runId + "/comprehensive-feedbacks")
                    .with(bearer(member.accessToken())))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].metricType").value("PITCH"))
            .andExpect(jsonPath("$[0].elementId").value(ea.toString()))
            .andExpect(jsonPath("$[1].metricType").value("RHYTHM"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode feedbacksJson = objectMapper.readTree(feedbacksBody);
    String firstFeedbackId = feedbacksJson.get(0).get("feedbackId").asString();

    mvc.perform(
            get("/api/v1/comprehensive-feedbacks/" + firstFeedbackId)
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.feedbackId").value(firstFeedbackId))
        .andExpect(jsonPath("$.runId").value(runId));

    mvc.perform(get("/api/v1/practice-runs/" + runId).with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.runId").value(runId));

    mvc.perform(
            get("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].runId").value(runId));

    // Exactly 1 run row and 2 feedback rows persisted for this session.
    assertThat(runs.findBySessionIdOrderByRunNumberAscIdAsc(sessionId)).hasSize(1);
    assertThat(feedbacks.findBySessionId(sessionId)).hasSize(2);
  }

  @Test
  void rejectsFeedbackReferencingMeasureOfAnotherPartInSameVersion() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreMultiPart");
    UUID part1 = scores.createScorePart(leader, score, "1st");
    UUID part2 = scores.createScorePart(leader, score, "2nd");
    UUID versionId = versions.createFirstDraft(leader, score);
    Result rec =
        recognition.complete(
            versionId,
            Spec.of(
                MeasureSpec.of(
                    part1,
                    "p1-m1",
                    "1",
                    1,
                    ElementSpec.note(
                        "p1-e1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    part2,
                    "p2-m1",
                    "1",
                    1,
                    ElementSpec.note(
                        "p2-e1", 0.0, 1.0, Map.of("pitch", "G4"), RecognitionStatus.RECOGNIZED))));
    final UUID otherPartMeasure = rec.measures().get(1).getId();
    versions.publish(leader, versionId);

    Instant sessionStart = NOW.minusSeconds(1800);
    UUID sessionId = practice.createSession(member, versionId, part1, sessionStart);

    Map<String, Object> otherPartFeedback =
        PracticeFixtures.feedback(otherPartMeasure, null, "PITCH", "OUT_OF_RANGE", 0.85);
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.runBody(
                            1,
                            sessionStart.plusSeconds(60).toString(),
                            sessionStart.plusSeconds(300).toString(),
                            List.of(otherPartFeedback)))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REFERENCE"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/invalid-reference"));

    assertThat(runs.findBySessionIdOrderByRunNumberAscIdAsc(sessionId)).isEmpty();
  }

  @Test
  void truncatesSubMicrosecondRunTimestampsBeforeValidationFingerprintingAndStorage()
      throws Exception {
    Account conductor = auth.newAccount("conductor-micro");
    Account leader = auth.newAccount("leader-micro");
    Account member = auth.newAccount("member-micro");

    UUID root = org.createOrchestra(conductor, "OrchestraMicro");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreMicro");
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
                        "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    UUID m1 = rec.measures().get(0).getId();
    versions.publish(leader, va);

    UUID sessionId = practice.createSession(member, va, sp, Instant.parse("2026-11-05T08:30:00Z"));
    Map<String, Object> fb = PracticeFixtures.feedback(m1, null, "PITCH", "WITHIN", 0.90);

    // Sub-microsecond pair: 100ns vs 400ns both truncate to 08:31:00Z -> 400 TIMESTAMP_ORDER
    // (instead of passing Java ordering and crashing PostgreSQL CHECK with 500).
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.runBody(
                            1,
                            "2026-11-05T08:31:00.000000100Z",
                            "2026-11-05T08:31:00.000000400Z",
                            List.of(fb)))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("TIMESTAMP_ORDER"));

    // Valid sub-microsecond timestamps are truncated to micros before fingerprinting and storage.
    String createdBody =
        mvc.perform(
                post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        objectMapper.writeValueAsString(
                            PracticeFixtures.runBody(
                                1,
                                "2026-11-05T08:31:00.123456789Z",
                                "2026-11-05T08:35:00.987654999Z",
                                List.of(fb)))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.startedAt").value("2026-11-05T08:31:00.123456Z"))
            .andExpect(jsonPath("$.endedAt").value("2026-11-05T08:35:00.987654Z"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    String runId = objectMapper.readTree(createdBody).get("runId").asString();

    // Reading back from DB returns the exact truncated microsecond timestamps (no rounding drift).
    mvc.perform(get("/api/v1/practice-runs/" + runId).with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.startedAt").value("2026-11-05T08:31:00.123456Z"))
        .andExpect(jsonPath("$.endedAt").value("2026-11-05T08:35:00.987654Z"));

    // Replay with the microsecond-truncated form matches the stored fingerprint -> 200 OK.
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        PracticeFixtures.runBody(
                            1,
                            "2026-11-05T08:31:00.123456Z",
                            "2026-11-05T08:35:00.987654Z",
                            List.of(fb)))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.runId").value(runId));
  }

  @Test
  void rejectsNonFiniteNumbersInRunSnapshotsAndFeedbackWithValidationProblem() throws Exception {
    Account conductor = auth.newAccount("conductor-rinf");
    Account leader = auth.newAccount("leader-rinf");
    Account member = auth.newAccount("member-rinf");

    UUID root = org.createOrchestra(conductor, "OrchestraRInf");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreRInf");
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
                        "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    UUID m1 = rec.measures().get(0).getId();
    versions.publish(leader, va);

    UUID sessionId = practice.createSession(member, va, sp, Instant.parse("2026-11-05T08:30:00Z"));

    // 1. 1e400 in feedback confidence -> 400 validation problem.
    String infConfidence =
        """
        {
          "runNumber": 1,
          "rangeSnapshot": {"fromMeasure": 1},
          "startedAt": "2026-11-05T08:31:00Z",
          "endedAt": "2026-11-05T08:35:00Z",
          "comprehensiveFeedbacks": [
            {
              "measureId": "%s",
              "metricType": "PITCH",
              "basisSnapshot": {},
              "observationPayload": {},
              "judgmentStatus": "WITHIN",
              "confidence": 1e400,
              "analyzerVersion": "v1"
            }
          ]
        }
        """
            .formatted(m1);
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(infConfidence))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.detail").value("Validation failed"))
        .andExpect(jsonPath("$.errors[0].field").value("comprehensiveFeedbacks[0].confidence"));

    // 2. 1e400 inside run rangeSnapshot -> 400 validation problem.
    String infRange =
        """
        {
          "runNumber": 1,
          "rangeSnapshot": {"bound": 1e400},
          "startedAt": "2026-11-05T08:31:00Z",
          "endedAt": "2026-11-05T08:35:00Z",
          "comprehensiveFeedbacks": []
        }
        """;
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(infRange))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("rangeSnapshot"));

    // 3. 1e400 inside feedback basisSnapshot -> 400 validation problem.
    String infBasis =
        """
        {
          "runNumber": 1,
          "rangeSnapshot": {},
          "startedAt": "2026-11-05T08:31:00Z",
          "endedAt": "2026-11-05T08:35:00Z",
          "comprehensiveFeedbacks": [
            {
              "measureId": "%s",
              "metricType": "PITCH",
              "basisSnapshot": {"tolerance": 1e400},
              "observationPayload": {},
              "judgmentStatus": "WITHIN",
              "confidence": 0.9,
              "analyzerVersion": "v1"
            }
          ]
        }
        """
            .formatted(m1);
    mvc.perform(
            post("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(infBasis))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("comprehensiveFeedbacks[0].basisSnapshot"));

    assertThat(runs.findBySessionIdOrderByRunNumberAscIdAsc(sessionId)).isEmpty();
  }
}
