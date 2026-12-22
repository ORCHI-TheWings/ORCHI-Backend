package com.thewings.orchi.account;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Tokens;
import com.thewings.orchi.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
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

/** AT-11: withdrawal clears the account and blocks its access token at once. */
class WithdrawIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Autowired JdbcTemplate jdbc;

  AuthFixtures auth;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
  }

  @Test
  void withdrawClearsAccountAndBlocksAccessToken() throws Exception {
    // The database is shared by all tests, so "a@orchi.test" gets a unique suffix.
    String email = AuthFixtures.uniqueEmail("a");
    UUID userId = auth.signUp(email, "secret123", "가");
    Tokens tokens = auth.login(email, "secret123");

    // 1. Withdraw with the access token.
    JsonNode withdrawn =
        objectMapper.readTree(
            mvc.perform(
                    post("/api/v1/users/" + userId + "/withdraw")
                        .with(bearer(tokens.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId.toString()))
                .andExpect(jsonPath("$.accountStatus").value("WITHDRAWN"))
                .andExpect(jsonPath("$.displayName").value("탈퇴한 사용자"))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    assertThat(withdrawn.has("email")).isTrue();
    assertThat(withdrawn.get("email").isNull()).isTrue();
    Map<String, Object> row =
        jdbc.queryForMap(
            "SELECT email, password_hash, account_status FROM users WHERE user_id = ?", userId);
    assertThat(row)
        .containsEntry("email", null)
        .containsEntry("password_hash", null)
        .containsEntry("account_status", "WITHDRAWN");

    // 2. The same access token is rejected at once.
    mvc.perform(get("/api/v1/users/" + userId).with(bearer(tokens.accessToken())))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("ACCOUNT_WITHDRAWN"));

    // 3. The refresh token is revoked.
    mvc.perform(
            post("/api/v1/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(auth.json(Map.of("refreshToken", tokens.refreshToken()))))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));

    // 4. The email can sign up again as a new user.
    UUID again = auth.signUp(email, "secret123", "가");
    assertThat(again).isNotEqualTo(userId);
  }
}
