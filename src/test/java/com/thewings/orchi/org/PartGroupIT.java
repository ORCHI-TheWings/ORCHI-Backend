package com.thewings.orchi.org;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-13: creating an orchestra makes the caller its LEADER. */
class PartGroupIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Test
  void creatingRootGroupMakesCallerLeader() throws Exception {
    AuthFixtures auth = new AuthFixtures(mvc, objectMapper);
    Account u = auth.newAccount("u");

    MvcResult created =
        mvc.perform(
                post("/api/v1/part-groups")
                    .with(bearer(u.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(auth.json(Map.of("name", "합주단"))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.name").value("합주단"))
            .andExpect(jsonPath("$.parentGroupId").doesNotExist())
            .andExpect(jsonPath("$.groupStatus").value("ACTIVE"))
            .andReturn();
    JsonNode group = body(created);
    String groupId = group.get("groupId").asString();
    assertThat(group.get("rootGroupId").asString()).isEqualTo(groupId);
    assertThat(created.getResponse().getHeader("Location"))
        .isEqualTo("/api/v1/part-groups/" + groupId);

    mvc.perform(get("/api/v1/users/" + u.userId() + "/memberships").with(bearer(u.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page.totalElements").value(1))
        .andExpect(jsonPath("$.content.length()").value(1))
        .andExpect(jsonPath("$.content[0].userId").value(u.userId().toString()))
        .andExpect(jsonPath("$.content[0].groupId").value(groupId))
        .andExpect(jsonPath("$.content[0].rootGroupId").value(groupId))
        .andExpect(jsonPath("$.content[0].role").value("LEADER"))
        .andExpect(jsonPath("$.content[0].membershipStatus").value("ACTIVE"));
  }

  private JsonNode body(MvcResult result) throws Exception {
    return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
  }
}
