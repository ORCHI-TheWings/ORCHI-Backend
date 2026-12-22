package com.thewings.orchi.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-09: a refresh token is replaced on every use, and of two concurrent uses only one wins. */
class AuthRefreshIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Autowired JdbcTemplate jdbc;

  AuthFixtures auth;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
  }

  @Test
  void refreshRotatesAndOnlyOneConcurrentRefreshWins() throws Exception {
    Account user = auth.newAccount("a");
    String r1 = user.refreshToken();
    String r2 = auth.login(user.email(), user.password()).refreshToken();

    // 1. R1 gives a new pair and is revoked.
    MockHttpServletResponse rotated =
        refresh(r1)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").isNotEmpty())
            .andExpect(jsonPath("$.accessTokenExpiresAt").isNotEmpty())
            .andExpect(jsonPath("$.refreshToken").isNotEmpty())
            .andReturn()
            .getResponse();
    JsonNode pair = objectMapper.readTree(rotated.getContentAsString(StandardCharsets.UTF_8));
    assertThat(pair.get("refreshToken").asString()).isNotIn(r1, r2);
    assertThat(revokedAt(r1)).isEqualTo(Timestamp.from(NOW));
    assertThat(revokedAt(pair.get("refreshToken").asString())).isNull();

    // 2. R1 again.
    refresh(r1)
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));

    // 3. Two concurrent uses of R2.
    CountDownLatch start = new CountDownLatch(1);
    Callable<MockHttpServletResponse> useR2 =
        () -> {
          start.await();
          return refresh(r2).andReturn().getResponse();
        };
    ExecutorService pool = Executors.newFixedThreadPool(2);
    List<MockHttpServletResponse> responses = new ArrayList<>();
    try {
      Future<MockHttpServletResponse> first = pool.submit(useR2);
      Future<MockHttpServletResponse> second = pool.submit(useR2);
      start.countDown();
      responses.add(first.get(30, TimeUnit.SECONDS));
      responses.add(second.get(30, TimeUnit.SECONDS));
    } finally {
      pool.shutdownNow();
    }
    assertThat(responses)
        .extracting(MockHttpServletResponse::getStatus)
        .containsExactlyInAnyOrder(200, 401);
    MockHttpServletResponse loser =
        responses.stream()
            .filter(response -> response.getStatus() == 401)
            .findFirst()
            .orElseThrow();
    JsonNode loserBody = objectMapper.readTree(loser.getContentAsString(StandardCharsets.UTF_8));
    assertThat(loserBody.get("code").asString()).isEqualTo("INVALID_REFRESH_TOKEN");
    assertThat(revokedAt(r2)).isEqualTo(Timestamp.from(NOW));
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM refresh_token WHERE user_id = ? AND revoked_at IS NULL",
                Integer.class,
                user.userId()))
        .as("unrevoked tokens: the rotated R1 and the winner of R2")
        .isEqualTo(2);
  }

  private ResultActions refresh(String refreshToken) throws Exception {
    return mvc.perform(
        post("/api/v1/auth/refresh")
            .contentType(MediaType.APPLICATION_JSON)
            .content(auth.json(Map.of("refreshToken", refreshToken))));
  }

  private Timestamp revokedAt(String refreshToken) {
    return jdbc.queryForObject(
        "SELECT revoked_at FROM refresh_token WHERE token_hash = ?",
        Timestamp.class,
        AuthFixtures.refreshTokenHash(refreshToken));
  }
}
