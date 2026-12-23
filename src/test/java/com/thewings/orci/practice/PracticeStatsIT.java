package com.thewings.orci.practice;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import java.sql.Timestamp;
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
import tools.jackson.databind.ObjectMapper;

/**
 * AT-61 and D20: practice-time stats attribute sessions to the start date in the user's timezone,
 * enforce 365-day / today bounds, accept ranges that start before the sign-up, and expose
 * SQL-summed lifetime stats.
 */
class PracticeStatsIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired JdbcTemplate jdbc;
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
    // Signed up on Wednesday 2026-11-04 09:00 Asia/Seoul.
    setSignUpAt(member.userId(), Instant.parse("2026-11-04T00:00:00Z"));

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
    final UUID sessionX =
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

    // First query: totalSeconds = 2400, daily = [(2026-11-04, 1800), (2026-11-05, 600)], and SQL
    // selects only started_at & credited_seconds (not jsonb snapshots).
    List<String> statsSql =
        SqlCapture.capture(
            () -> {
              try {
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
              } catch (Exception exception) {
                throw new AssertionError(exception);
              }
            });
    assertThat(statsSql)
        .anyMatch(
            sql -> {
              String lower = sql.toLowerCase(Locale.ROOT);
              return lower.contains("practice_session")
                  && lower.contains("started_at")
                  && lower.contains("credited_seconds")
                  && !lower.contains("range_snapshot")
                  && !lower.contains("judgment_snapshot")
                  && !lower.contains("accompaniment_snapshot");
            });

    // The whole week from Monday 2026-11-02, before the sign-up -> the same total, no entries for
    // days without sessions.
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2026-11-02")
                .param("to", "2026-11-05")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalSeconds").value(2400))
        .andExpect(jsonPath("$.daily.length()").value(2))
        .andExpect(jsonPath("$.daily[0].date").value("2026-11-04"))
        .andExpect(jsonPath("$.daily[1].date").value("2026-11-05"));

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
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("from"));
  }

  @Test
  void validatesStatsRangeAgainst365DaysTodayAndOrder() throws Exception {
    // Signed up today (NOW = 2026-11-05T09:00:00Z), 2026-11-05 in Asia/Seoul.
    Account member = auth.newAccount("member-d20");
    final Account other = auth.newAccount("other-d20");

    // Valid 365-day inclusive range (2025-11-06 .. 2026-11-05 = 365 days inclusive) -> 200.
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2025-11-06")
                .param("to", "2026-11-05")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalSeconds").value(0));

    // 366-day inclusive range (2025-11-05 .. 2026-11-05 = 366 days) -> 400 with errors[{field:to}].
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2025-11-05")
                .param("to", "2026-11-05")
                .with(bearer(member.accessToken())))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.title").value("Bad Request"))
        .andExpect(jsonPath("$.detail").value("Validation failed"))
        .andExpect(jsonPath("$.errors[0].field").value("to"))
        .andExpect(jsonPath("$.errors[0].message").isNotEmpty());

    // Ranges that end before the sign-up are empty, down to the earliest four-digit year -> 200.
    for (List<String> range :
        List.of(List.of("2023-12-31", "2024-01-05"), List.of("0000-01-01", "0000-01-02"))) {
      mvc.perform(
              get("/api/v1/users/" + member.userId() + "/practice-stats")
                  .param("from", range.get(0))
                  .param("to", range.get(1))
                  .with(bearer(member.accessToken())))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.totalSeconds").value(0))
          .andExpect(jsonPath("$.daily.length()").value(0));
    }

    // to after today in User.timezone (2026-11-06 > 2026-11-05) -> 400 with errors[{field:to}].
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2026-11-05")
                .param("to", "2026-11-06")
                .with(bearer(member.accessToken())))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("to"))
        .andExpect(jsonPath("$.errors[0].message").isNotEmpty());

    // from > to -> 400 with errors[{field:from}].
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2026-11-05")
                .param("to", "2026-11-04")
                .with(bearer(member.accessToken())))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("from"));

    // Extreme dates are rejected with 400 (never 500).
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "+999999999-12-31")
                .param("to", "+999999999-12-31")
                .with(bearer(member.accessToken())))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("to"));

    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "-999999-01-01")
                .param("to", "-999999-01-02")
                .with(bearer(member.accessToken())))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("from"));

    // SELF (404-before-403) checks run before date validation.
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats")
                .param("from", "2026-11-05")
                .param("to", "2026-11-04")
                .with(bearer(other.accessToken())))
        .andExpect(status().isForbidden());

    mvc.perform(
            get("/api/v1/users/" + Ids.next() + "/practice-stats")
                .param("from", "2026-11-05")
                .param("to", "2026-11-04")
                .with(bearer(other.accessToken())))
        .andExpect(status().isNotFound());
  }

  @Test
  void lifetimeStatsSumsAllSessionsInSqlAndEnforcesSelfAccess() throws Exception {
    Account conductor = auth.newAccount("conductor-life");
    Account leader = auth.newAccount("leader-life");
    Account member = auth.newAccount("member-life");
    final Account other = auth.newAccount("other-life");

    // 0 when the user has no sessions.
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats/lifetime")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalSeconds").value(0));

    UUID root = org.createOrchestra(conductor, "OrchestraLife");
    UUID partGroup = org.createSubGroup(conductor, root, "Strings", leader.userId());
    org.addMember(leader, partGroup, member.userId());

    UUID score = scores.createScore(leader, partGroup, "ScoreLife");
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

    // Two sessions more than 1 year apart (2024-06-01: 1800s; 2026-11-05: 600s) + 1 IN_PROGRESS
    // session (0s).
    final UUID oldSession =
        practice.createCompletedSession(
            member,
            va,
            sp,
            Instant.parse("2024-06-01T10:00:00Z"),
            Instant.parse("2024-06-01T10:30:00Z"));
    practice.createCompletedSession(
        member,
        va,
        sp,
        Instant.parse("2026-11-05T01:00:00Z"),
        Instant.parse("2026-11-05T01:10:00Z"));
    practice.createSession(member, va, sp, Instant.parse("2026-11-05T08:00:00Z"));

    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats/lifetime")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalSeconds").value(2400));

    // Deleting the old session reduces the lifetime total immediately.
    mvc.perform(
            delete("/api/v1/practice-sessions/" + oldSession).with(bearer(member.accessToken())))
        .andExpect(status().isNoContent());

    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats/lifetime")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.totalSeconds").value(600));

    // SELF access rules: another existing user -> 403, unknown userId -> 404.
    mvc.perform(
            get("/api/v1/users/" + member.userId() + "/practice-stats/lifetime")
                .with(bearer(other.accessToken())))
        .andExpect(status().isForbidden());

    mvc.perform(
            get("/api/v1/users/" + Ids.next() + "/practice-stats/lifetime")
                .with(bearer(member.accessToken())))
        .andExpect(status().isNotFound());
  }

  private void setSignUpAt(UUID userId, Instant at) {
    jdbc.update(
        "UPDATE users SET status_changed_at = ? WHERE user_id = ?", Timestamp.from(at), userId);
  }
}
