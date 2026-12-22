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
import com.thewings.orchi.support.OrgFixtures;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/** AT-14: creating a sub-group moves a LEADER from the same tree instead of adding one. */
class SubGroupIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Autowired JdbcTemplate jdbc;

  AuthFixtures auth;

  @Test
  void createSubGroupMovesExistingMemberAsLeader() throws Exception {
    auth = new AuthFixtures(mvc, objectMapper);
    OrgFixtures org = new OrgFixtures(mvc, objectMapper);
    Account c = auth.newAccount("c");
    Account m = auth.newAccount("m");
    Account x = auth.newAccount("x");
    UUID r = org.createOrchestra(c, "합주단");
    UUID membershipOfM = org.addMember(c, r, m.userId());

    // 1. A member of the tree becomes LEADER of the new group: the same membership moves.
    UUID violins =
        groupId(
            createSubGroup(c, r, "바이올린", m.userId())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parentGroupId").value(r.toString()))
                .andExpect(jsonPath("$.rootGroupId").value(r.toString()))
                .andExpect(jsonPath("$.groupStatus").value("ACTIVE")));
    mvc.perform(get("/api/v1/memberships/" + membershipOfM).with(bearer(m.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.groupId").value(violins.toString()))
        .andExpect(jsonPath("$.rootGroupId").value(r.toString()))
        .andExpect(jsonPath("$.role").value("LEADER"))
        .andExpect(jsonPath("$.membershipStatus").value("ACTIVE"));
    assertThat(activeMembershipsInTree(m.userId(), r)).isEqualTo(1);

    // 2. A user outside the tree gets a new LEADER membership.
    UUID cellos = groupId(createSubGroup(c, r, "첼로", x.userId()).andExpect(status().isCreated()));
    mvc.perform(get("/api/v1/users/" + x.userId() + "/memberships").with(bearer(x.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content.length()").value(1))
        .andExpect(jsonPath("$.content[0].groupId").value(cellos.toString()))
        .andExpect(jsonPath("$.content[0].rootGroupId").value(r.toString()))
        .andExpect(jsonPath("$.content[0].role").value("LEADER"))
        .andExpect(jsonPath("$.content[0].membershipStatus").value("ACTIVE"));
    assertThat(activeMembershipsInTree(x.userId(), r)).isEqualTo(1);

    // 3. The LEADER of a sub-group cannot create a sub-group of the root.
    createSubGroup(m, r, "비올라", m.userId()).andExpect(status().isForbidden());
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM part_group WHERE parent_group_id = ?", Integer.class, r))
        .isEqualTo(2);
  }

  private ResultActions createSubGroup(Account caller, UUID parent, String name, UUID leader)
      throws Exception {
    return mvc.perform(
        post("/api/v1/part-groups/" + parent + "/part-groups")
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(auth.json(Map.of("name", name, "leaderUserId", leader))));
  }

  private UUID groupId(ResultActions result) throws Exception {
    String body = result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    return UUID.fromString(objectMapper.readTree(body).get("groupId").asString());
  }

  private int activeMembershipsInTree(UUID userId, UUID root) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM membership"
            + " WHERE user_id = ? AND root_group_id = ? AND membership_status = 'ACTIVE'",
        Integer.class,
        userId,
        root);
  }
}
