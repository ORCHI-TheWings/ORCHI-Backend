package com.thewings.orchi.account;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import java.sql.Timestamp;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

/** AT-70: logout revokes only the caller's own token that it names. */
class AuthLogoutIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Autowired JdbcTemplate jdbc;

  AuthFixtures auth;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
  }

  @Test
  void logoutRevokesOnlyOwnToken() throws Exception {
    Account u1 = auth.newAccount("u1");
    String r1a = u1.refreshToken();
    String r1b = auth.login(u1.email(), u1.password()).refreshToken();
    String r2 = auth.newAccount("u2").refreshToken();
    String t1 = u1.accessToken();

    // 1. No access token.
    mvc.perform(logoutRequest(r1a)).andExpect(status().isUnauthorized());
    assertThat(revokedAt(r1a)).isNull();

    // 2. Own token.
    mvc.perform(logoutRequest(r1a).with(bearer(t1))).andExpect(status().isNoContent());
    assertThat(revokedAt(r1a)).isEqualTo(Timestamp.from(NOW));

    // 3. The revoked token no longer refreshes.
    refresh(r1a)
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));

    // 4. The other token of the same user still does.
    refresh(r1b).andExpect(status().isOk());

    // 5. Another user's token is left alone.
    mvc.perform(logoutRequest(r2).with(bearer(t1))).andExpect(status().isNoContent());
    assertThat(revokedAt(r2)).isNull();

    // 6. ... and still refreshes.
    refresh(r2).andExpect(status().isOk());

    // 7. An unknown value.
    mvc.perform(logoutRequest("not-a-token").with(bearer(t1))).andExpect(status().isNoContent());
  }

  private MockHttpServletRequestBuilder logoutRequest(String refreshToken) {
    return post("/api/v1/auth/logout")
        .contentType(MediaType.APPLICATION_JSON)
        .content(auth.json(Map.of("refreshToken", refreshToken)));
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
