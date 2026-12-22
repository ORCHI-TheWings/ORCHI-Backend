package com.thewings.orchi.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-07: sign-up creates a user and rejects a second account with the same email. */
class UserSignupIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Autowired JdbcTemplate jdbc;

  @Test
  void signupCreatesUserAndRejectsDuplicateEmail() throws Exception {
    // The database is shared by all tests, so "a@orchi.test" gets a unique suffix.
    String email = AuthFixtures.uniqueEmail("a");
    String body =
        new AuthFixtures(mvc, objectMapper)
            .json(Map.of("email", email, "password", "secret123", "displayName", "가"));

    MvcResult created =
        mvc.perform(post("/api/v1/users").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.email").value(email))
            .andExpect(jsonPath("$.displayName").value("가"))
            .andExpect(jsonPath("$.accountStatus").value("ACTIVE"))
            .andExpect(jsonPath("$.timezone").value("Asia/Seoul"))
            .andExpect(jsonPath("$.password").doesNotExist())
            .andExpect(jsonPath("$.passwordHash").doesNotExist())
            .andReturn();
    JsonNode user =
        objectMapper.readTree(created.getResponse().getContentAsString(StandardCharsets.UTF_8));
    UUID userId = UUID.fromString(user.get("userId").asString());
    assertThat(user.propertyNames())
        .containsExactlyInAnyOrder("userId", "email", "displayName", "accountStatus", "timezone");
    assertThat(created.getResponse().getHeader("Location")).isEqualTo("/api/v1/users/" + userId);

    mvc.perform(post("/api/v1/users").contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(header().doesNotExist("Location"))
        .andExpect(jsonPath("$.status").value(409))
        .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_REGISTERED"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/email-already-registered"));

    assertThat(
            jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT account_status FROM users WHERE user_id = ?", String.class, userId))
        .isEqualTo("ACTIVE");
  }
}
