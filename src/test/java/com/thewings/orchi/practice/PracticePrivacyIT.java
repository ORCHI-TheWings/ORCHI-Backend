package com.thewings.orchi.practice;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-62: personal practice results are private even from LEADERs, practice history keeps superseded
 * versions readable to the owner only, and hard-deleting a session cascades all child rows.
 */
class PracticePrivacyIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired PracticeSessionRepository sessions;
  @Autowired PracticeRunRepository runs;
  @Autowired ComprehensiveFeedbackRepository feedbacks;
  @Autowired PracticeReportRepository reports;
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
   * AT-62: LEADER cannot read MEMBER's session, runs, feedbacks, report (404) or session list
   * (403); MEMBER can read superseded V1 and its measures via PracticeHistoryLookup with null
   * readiness while MEMBER N without history gets 404; DELETE removes session and all child rows.
   */
  @Test
  void onlyOwnerSeesResultsAndHistoryKeepsOldVersion() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account memberM = auth.newAccount("member-m");
    Account memberN = auth.newAccount("member-n");

    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, memberM.userId());
    org.addMember(leader, partGroup, memberN.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreA");
    UUID sp = scores.createScorePart(leader, score, "1st");
    UUID v1 = versions.createFirstDraft(leader, score);
    Result v1Rec =
        recognition.complete(
            v1,
            Spec.of(
                MeasureSpec.of(
                    sp,
                    "m-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    UUID m1 = v1Rec.measures().get(0).getId();
    UUID e1 = v1Rec.elements().get(0).getId();
    versions.publish(leader, v1);

    // M completes session S on V1 with 1 run, 1 feedback, and 1 report.
    Instant start = NOW.minusSeconds(1800);
    UUID sessionId = practice.createSession(memberM, v1, sp, start);
    UUID runId =
        practice.createRun(
            memberM,
            sessionId,
            1,
            start.plusSeconds(60),
            start.plusSeconds(300),
            List.of(PracticeFixtures.feedback(m1, e1, "PITCH", "WITHIN", 0.91)));
    practice.endSession(memberM, sessionId, start.plusSeconds(600));

    String feedbacksJson =
        mvc.perform(
                get("/api/v1/practice-runs/" + runId + "/comprehensive-feedbacks")
                    .with(bearer(memberM.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    final UUID feedbackId =
        UUID.fromString(objectMapper.readTree(feedbacksJson).get(0).get("feedbackId").asString());

    // Publish V2 so V1 becomes SUPERSEDED.
    UUID v2 = versions.deriveDraft(leader, score, v1);
    versions.publish(leader, v2);

    // 1. LEADER L querying M's session, runs, feedbacks, report -> all 404.
    mvc.perform(get("/api/v1/practice-sessions/" + sessionId).with(bearer(leader.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/api/v1/practice-sessions/" + sessionId + "/practice-runs")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/practice-runs/" + runId).with(bearer(leader.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/api/v1/practice-runs/" + runId + "/comprehensive-feedbacks")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/api/v1/comprehensive-feedbacks/" + feedbackId).with(bearer(leader.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/api/v1/practice-sessions/" + sessionId + "/practice-report")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isNotFound());

    // 2. LEADER L querying M's session list -> 403.
    mvc.perform(
            get("/api/v1/users/" + memberM.userId() + "/practice-sessions")
                .with(bearer(leader.accessToken())))
        .andExpect(status().isForbidden());

    // 3. M querying own session list -> 200 containing S.
    mvc.perform(
            get("/api/v1/users/" + memberM.userId() + "/practice-sessions")
                .with(bearer(memberM.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page.totalElements").value(1))
        .andExpect(jsonPath("$.content[0].sessionId").value(sessionId.toString()));

    // 4. M querying superseded V1 and its measures -> both 200, V1 readiness is null.
    mvc.perform(get("/api/v1/score-versions/" + v1).with(bearer(memberM.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionId").value(v1.toString()))
        .andExpect(jsonPath("$.versionStatus").value("SUPERSEDED"))
        .andExpect(jsonPath("$.readiness").value(nullValue()))
        .andExpect(jsonPath("$.uncertainElementCount").value(nullValue()));

    mvc.perform(
            get("/api/v1/score-versions/" + v1 + "/measures").with(bearer(memberM.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].measureId").value(m1.toString()));

    // 5. MEMBER N (no session on V1) querying superseded V1 -> 404.
    mvc.perform(get("/api/v1/score-versions/" + v1).with(bearer(memberN.accessToken())))
        .andExpect(status().isNotFound());

    // 6. M deletes S -> 204, and session + run + feedback + report rows are all gone.
    mvc.perform(
            delete("/api/v1/practice-sessions/" + sessionId).with(bearer(memberM.accessToken())))
        .andExpect(status().isNoContent());

    assertThat(sessions.findById(sessionId)).isEmpty();
    assertThat(runs.findBySessionIdOrderByRunNumberAscIdAsc(sessionId)).isEmpty();
    assertThat(feedbacks.findBySessionId(sessionId)).isEmpty();
    assertThat(reports.findBySessionId(sessionId)).isEmpty();

    // 7. M querying deleted S -> 404 (and V1 is no longer accessible via history either).
    mvc.perform(get("/api/v1/practice-sessions/" + sessionId).with(bearer(memberM.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/score-versions/" + v1).with(bearer(memberM.accessToken())))
        .andExpect(status().isNotFound());
  }

  @Test
  void historyKeepsScoreAndVersionReadableAfterLeavingGroup() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    final UUID membershipId = org.addMember(leader, partGroup, member.userId());

    UUID scoreId = scores.createScore(leader, partGroup, "ScoreHistory");
    UUID sp = scores.createScorePart(leader, scoreId, "1st");
    UUID v1 = versions.createFirstDraft(leader, scoreId);
    recognition.complete(
        v1,
        Spec.of(
            MeasureSpec.of(
                sp,
                "m-1",
                "1",
                1,
                ElementSpec.note(
                    "e-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, v1);

    Instant start = NOW.minusSeconds(1800);
    practice.createCompletedSession(member, v1, sp, start, start.plusSeconds(300));

    // Member leaves the group; PracticeHistoryLookup still allows reading the score and V1.
    mvc.perform(
            post("/api/v1/memberships/" + membershipId + "/leave")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk());

    mvc.perform(get("/api/v1/scores/" + scoreId).with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.scoreId").value(scoreId.toString()));
    mvc.perform(get("/api/v1/score-versions/" + v1).with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.versionId").value(v1.toString()));
  }
}
