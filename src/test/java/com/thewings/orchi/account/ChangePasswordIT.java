package com.thewings.orchi.account;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-10: changing the password revokes every earlier refresh token. */
class ChangePasswordIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  AuthFixtures auth;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
  }

  @Test
  void changePasswordRevokesAllRefreshTokens() throws Exception {
    Account user = auth.newAccount("u");
    String r1 = user.refreshToken();
    String r2 = auth.login(user.email(), user.password()).refreshToken();

    // 1. Wrong current password.
    changePassword(user, "wrong-password", "newsecret1")
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));

    // 2. Correct current password.
    JsonNode pair =
        objectMapper.readTree(
            changePassword(user, user.password(), "newsecret1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.accessTokenExpiresAt").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    String r3 = pair.get("refreshToken").asString();
    assertThat(r3).isNotIn(r1, r2);

    // 3. Earlier refresh tokens.
    for (String revoked : new String[] {r1, r2}) {
      refresh(revoked)
          .andExpect(status().isUnauthorized())
          .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
    }

    // 4. The refresh token of the change.
    refresh(r3).andExpect(status().isOk()).andExpect(jsonPath("$.refreshToken").isNotEmpty());

    // 5. New password works, old one does not.
    login(user.email(), "newsecret1")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken").isNotEmpty());
    login(user.email(), user.password())
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
  }

  private ResultActions changePassword(Account user, String current, String next) throws Exception {
    return mvc.perform(
        post("/api/v1/users/" + user.userId() + "/change-password")
            .with(bearer(user.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(auth.json(Map.of("currentPassword", current, "newPassword", next))));
  }

  private ResultActions refresh(String refreshToken) throws Exception {
    return mvc.perform(
        post("/api/v1/auth/refresh")
            .contentType(MediaType.APPLICATION_JSON)
            .content(auth.json(Map.of("refreshToken", refreshToken))));
  }

  private ResultActions login(String email, String password) throws Exception {
    return mvc.perform(
        post("/api/v1/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content(auth.json(Map.of("email", email, "password", password))));
  }
}
