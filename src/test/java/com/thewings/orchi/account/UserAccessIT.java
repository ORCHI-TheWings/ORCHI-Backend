package com.thewings.orchi.account;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-12: others see only a summary of a user and cannot change the account. */
class UserAccessIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Autowired JdbcTemplate jdbc;

  AuthFixtures auth;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
  }

  @Test
  void othersSeeSummaryOnlyAndCannotEdit() throws Exception {
    Account u1 = auth.newAccount("u1");
    Account u2 = auth.newAccount("u2");

    // 1. Another user: summary only.
    JsonNode other =
        body(
            mvc.perform(get("/api/v1/users/" + u2.userId()).with(bearer(u1.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(u2.userId().toString()))
                .andExpect(jsonPath("$.displayName").value("u2")));
    assertThat(other.propertyNames()).containsExactlyInAnyOrder("userId", "displayName");

    // 2. Oneself: the whole user.
    JsonNode self =
        body(
            mvc.perform(get("/api/v1/users/" + u1.userId()).with(bearer(u1.accessToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(u1.email()))
                .andExpect(jsonPath("$.timezone").value("Asia/Seoul")));
    assertThat(self.propertyNames())
        .containsExactlyInAnyOrder("userId", "email", "displayName", "accountStatus", "timezone");

    // 3. Changing another user.
    patchUser(u1, u2, Map.of("displayName", "x")).andExpect(status().isForbidden());
    assertThat(displayName(u2)).isEqualTo("u2");

    // 4. Changing oneself.
    patchUser(u1, u1, Map.of("displayName", "나", "timezone", "Europe/Paris"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.displayName").value("나"))
        .andExpect(jsonPath("$.timezone").value("Europe/Paris"))
        .andExpect(jsonPath("$.email").value(u1.email()));
    assertThat(displayName(u1)).isEqualTo("나");
    assertThat(
            jdbc.queryForObject(
                "SELECT timezone FROM users WHERE user_id = ?", String.class, u1.userId()))
        .isEqualTo("Europe/Paris");

    // 5. Searching by email needs an active LEADER membership.
    mvc.perform(get("/api/v1/users").param("email", u2.email()).with(bearer(u1.accessToken())))
        .andExpect(status().isForbidden());

    // 6. No access token.
    mvc.perform(get("/api/v1/users/" + u1.userId())).andExpect(status().isUnauthorized());
  }

  private ResultActions patchUser(Account caller, Account target, Map<String, ?> body)
      throws Exception {
    return mvc.perform(
        patch("/api/v1/users/" + target.userId())
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(auth.json(body)));
  }

  private JsonNode body(ResultActions result) throws Exception {
    return objectMapper.readTree(
        result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
  }

  private String displayName(Account user) {
    return jdbc.queryForObject(
        "SELECT display_name FROM users WHERE user_id = ?", String.class, user.userId());
  }
}
