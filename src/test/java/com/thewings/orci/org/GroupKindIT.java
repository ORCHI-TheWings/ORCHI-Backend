package com.thewings.orci.org;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

/** AT-06 to AT-09: the kind of a group is fixed at creation and a personal group stays alone. */
class GroupKindIT extends IntegrationTestBase {

  private static final String GROUPS = "/api/v1/part-groups";

  private static final String REJECTED = "개인 그룹에는 구성원이나 하위 그룹을 추가할 수 없습니다";

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Autowired JdbcTemplate jdbc;

  AuthFixtures auth;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
  }

  @Test
  void personalKindIsFixedAtCreation() throws Exception {
    Account u = auth.newAccount("u");

    UUID group =
        groupId(
            send(post(GROUPS), u, "{\"name\":\"지수의 연습실\",\"kind\":\"PERSONAL\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("PERSONAL")));
    listMemberships(u)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page.totalElements").value(1))
        .andExpect(jsonPath("$.content.length()").value(1))
        .andExpect(jsonPath("$.content[0].groupId").value(group.toString()))
        .andExpect(jsonPath("$.content[0].role").value("LEADER"))
        .andExpect(jsonPath("$.content[0].membershipStatus").value("ACTIVE"));

    mvc.perform(get(GROUPS + "/" + group).with(bearer(u.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.kind").value("PERSONAL"));

    send(patch(GROUPS + "/" + group), u, "{\"name\":\"연습실\",\"kind\":\"ENSEMBLE\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("연습실"))
        .andExpect(jsonPath("$.kind").value("PERSONAL"));
    mvc.perform(get(GROUPS + "/" + group).with(bearer(u.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.name").value("연습실"))
        .andExpect(jsonPath("$.kind").value("PERSONAL"));

    mvc.perform(post(GROUPS + "/" + group + "/delete-group").with(bearer(u.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.groupStatus").value("DISCARDED"))
        .andExpect(jsonPath("$.kind").value("PERSONAL"));
  }

  @Test
  void kindDefaultsToEnsembleIncludingSubGroups() throws Exception {
    Account c = auth.newAccount("c");
    Account l = auth.newAccount("l");

    UUID root =
        groupId(
            send(post(GROUPS), c, "{\"name\":\"합주단\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("ENSEMBLE")));
    send(post(GROUPS), c, "{\"name\":\"합주단\",\"kind\":null}")
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.kind").value("ENSEMBLE"));

    UUID subGroup =
        groupId(
            createSubGroup(c, root, l.userId())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("ENSEMBLE")));
    mvc.perform(get(GROUPS + "/" + root + "/part-groups").with(bearer(c.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].groupId").value(subGroup.toString()))
        .andExpect(jsonPath("$[0].kind").value("ENSEMBLE"));

    // The database keeps sub-groups from becoming personal as well.
    assertThatThrownBy(
            () ->
                jdbc.update("UPDATE part_group SET kind = 'PERSONAL' WHERE group_id = ?", subGroup))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("ck_part_group_personal_root");
  }

  @Test
  void personalGroupRejectsMembersAndSubGroups() throws Exception {
    Account u = auth.newAccount("u");
    Account v = auth.newAccount("v");
    Account x = auth.newAccount("x");
    UUID p =
        groupId(
            send(post(GROUPS), u, "{\"name\":\"연습실\",\"kind\":\"PERSONAL\"}")
                .andExpect(status().isCreated()));

    addMember(u, p, v.userId())
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PERSONAL_GROUP"))
        .andExpect(jsonPath("$.title").value(REJECTED));
    createSubGroup(u, p, v.userId())
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PERSONAL_GROUP"));
    addMember(x, p, v.userId()).andExpect(status().isNotFound());
    // The kind is checked before the reference to the user.
    addMember(u, p, UUID.randomUUID())
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PERSONAL_GROUP"));

    assertThat(
            jdbc.queryForList(
                "SELECT user_id FROM membership"
                    + " WHERE group_id = ? AND membership_status = 'ACTIVE'",
                UUID.class,
                p))
        .containsExactly(u.userId());
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM part_group WHERE parent_group_id = ?", Integer.class, p))
        .isZero();
  }

  @Test
  void unknownKindIsRejected() throws Exception {
    Account u = auth.newAccount("u");

    send(post(GROUPS), u, "{\"name\":\"x\",\"kind\":\"BAND\"}").andExpect(status().isBadRequest());

    listMemberships(u)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page.totalElements").value(0))
        .andExpect(jsonPath("$.content.length()").value(0));
  }

  private ResultActions send(MockHttpServletRequestBuilder request, Account caller, String body)
      throws Exception {
    return mvc.perform(
        request
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private ResultActions addMember(Account caller, UUID group, UUID userId) throws Exception {
    return send(
        post(GROUPS + "/" + group + "/memberships"), caller, auth.json(Map.of("userId", userId)));
  }

  private ResultActions createSubGroup(Account caller, UUID parent, UUID leader) throws Exception {
    return send(
        post(GROUPS + "/" + parent + "/part-groups"),
        caller,
        auth.json(Map.of("name", "바이올린", "leaderUserId", leader)));
  }

  private ResultActions listMemberships(Account user) throws Exception {
    return mvc.perform(
        get("/api/v1/users/" + user.userId() + "/memberships").with(bearer(user.accessToken())));
  }

  private UUID groupId(ResultActions result) throws Exception {
    String body = result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    return UUID.fromString(objectMapper.readTree(body).get("groupId").asString());
  }
}
