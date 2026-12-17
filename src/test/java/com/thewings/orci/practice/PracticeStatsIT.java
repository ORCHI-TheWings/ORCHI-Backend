package com.thewings.orci.practice;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.jobs.JobService;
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
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** AT-61: practice-time stats attribute sessions to the start date in the user's timezone. */
class PracticeStatsIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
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
   * AT-61: sessions crossing midnight in Asia/Seoul are attributed entirely to their start date,
   * deleting a session removes its seconds from total and daily stats, and another user receives
   * 403.
   */
  @Test
  void statsAttributeToStartDateInUserTimezone() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member"); // default timezone = Asia/Seoul
    final Account other = auth.newAccount("other");

    UUID root = org.createOrchestra(conductor, "Orchestra");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreA");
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

    // X: 2026-11-04T14:50:00Z .. 15:20:00Z = 2026-11-04 23:50 .. 2026-11-05 00:20 Asia/Seoul
    // (1800s attributed to 2026-11-04).
    UUID sessionX =
        practice.createCompletedSession(
            member,
            va,
            sp,
            Instant.parse("2026-11-04T14:50:00Z"),
            Instant.parse("2026-11-04T15:20:00Z"));

    // Y: 2026-11-05T01:00:00Z .. 01:10:00Z = 2026-11-05 10:00 .. 10:10 Asia/Seoul (600s on
    // 2026-11-05).
    practice.createCompletedSession(
        member,
        va,
        sp,
        Instant.parse("2026-11-05T01:00:00Z"),
        Instant.parse("2026-11-05T01:10:00Z"));

    // First query: totalSeconds = 2400, daily = [(2026-11-04, 1800), (2026-11-05, 600)].
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2026-11-04")
                .param("to", "2026-11-05")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalSeconds").value(2400))
        .andExpect(jsonPath("$.daily.length()").value(2))
        .andExpect(jsonPath("$.daily[0].date").value("2026-11-04"))
        .andExpect(jsonPath("$.daily[0].seconds").value(1800))
        .andExpect(jsonPath("$.daily[1].date").value("2026-11-05"))
        .andExpect(jsonPath("$.daily[1].seconds").value(600));

    // Delete X -> 2400 becomes 600, 2026-11-04 entry disappears.
    mvc.perform(delete("/api/v1/practice-sessions/" + sessionX).with(bearer(member.accessToken())))
        .andExpect(status().isNoContent());

    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2026-11-04")
                .param("to", "2026-11-05")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalSeconds").value(600))
        .andExpect(jsonPath("$.daily.length()").value(1))
        .andExpect(jsonPath("$.daily[0].date").value("2026-11-05"))
        .andExpect(jsonPath("$.daily[0].seconds").value(600));

    // Another user querying M's stats -> 403; unknown userId -> 404; inverted range -> 400.
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2026-11-04")
                .param("to", "2026-11-05")
                .with(bearer(other.accessToken())))
        .andExpect(status().isForbidden());

    mvc.perform(
            get("/api/v1/users/" + Ids.next() + "/practice-stats")
                .param("from", "2026-11-04")
                .param("to", "2026-11-05")
                .with(bearer(member.accessToken())))
        .andExpect(status().isNotFound());

    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2026-11-05")
                .param("to", "2026-11-04")
                .with(bearer(member.accessToken())))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("from"));
  }

  @Test
  void rejectsExcessiveRangeAndExtremeDatesWithBadRequest() throws Exception {
    Account member = auth.newAccount("member-range");

    // 366 inclusive days (leap year) is accepted.
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2024-01-01")
                .param("to", "2024-12-31")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalSeconds").value(0));

    // 367 inclusive days exceeds the 366-day cap -> 400 validation error.
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2024-01-01")
                .param("to", "2025-01-01")
                .with(bearer(member.accessToken())))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("to"));

    // Extreme future date (would overflow LocalDate.plusDays(1) or PostgreSQL timestamptz) -> 400.
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "+999999999-12-31")
                .param("to", "+999999999-12-31")
                .with(bearer(member.accessToken())))
        .andExpect(status().isBadRequest());

    // Extreme past date (outside PostgreSQL timestamptz bounds) -> 400.
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "-999999-01-01")
                .param("to", "-999999-01-02")
                .with(bearer(member.accessToken())))
        .andExpect(status().isBadRequest());
  }
}
