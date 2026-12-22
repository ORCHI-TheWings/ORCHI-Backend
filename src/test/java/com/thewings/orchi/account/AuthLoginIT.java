package com.thewings.orchi.account;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** AT-08: login issues tokens, and its failures do not tell which field was wrong. */
class AuthLoginIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  AuthFixtures auth;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
  }

  @Test
  void loginIssuesTokensAndHidesWhichFieldFailed() throws Exception {
    String email = AuthFixtures.uniqueEmail("a");
    UUID userId = auth.signUp(email, "secret123", "가");

    // 1. Correct credentials.
    JsonNode tokens =
        body(
            login(email, "secret123")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(
                    jsonPath("$.accessTokenExpiresAt")
                        .value(NOW.plus(Duration.ofMinutes(15)).toString()))
                .andExpect(jsonPath("$.refreshToken").isNotEmpty()));
    mvc.perform(get("/api/v1/users/" + userId).with(bearer(tokens.get("accessToken").asString())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email").value(email));

    // 2. Wrong password.
    JsonNode wrongPassword =
        body(
            login(email, "wrong-password")
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS")));

    // 3. Unknown email.
    JsonNode unknownEmail =
        body(
            login(AuthFixtures.uniqueEmail("nobody"), "secret123")
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS")));

    assertThat(withoutInstance(wrongPassword)).isEqualTo(withoutInstance(unknownEmail));
    assertThat(wrongPassword.get("type").asString())
        .isEqualTo("https://orchi.app/problems/invalid-credentials");
  }

  private ResultActions login(String email, String password) throws Exception {
    return mvc.perform(
        post("/api/v1/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content(auth.json(Map.of("email", email, "password", password))));
  }

  private JsonNode body(ResultActions result) throws Exception {
    return objectMapper.readTree(
        result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  private static JsonNode withoutInstance(JsonNode problem) {
    ObjectNode copy = (ObjectNode) problem.deepCopy();
    copy.remove("instance");
    return copy;
  }
}
