package com.thewings.orchi.org;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.org.access.OrgAccess;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import java.nio.charset.StandardCharsets;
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

/** AT-18: the organisation rules reach the account operations and the view scope. */
class OrgAccessIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Autowired OrgAccess orgAccess;

  AuthFixtures auth;

  OrgFixtures org;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
  }

  @Test
  void leaderRulesReachAccountAndVisibility() throws Exception {
    Account l = auth.newAccount("l");
    Account m = auth.newAccount("m");
    Account o = auth.newAccount("o");
    UUID p = org.createOrchestra(l, "P");
    org.addMember(l, p, m.userId());

    // 1. A LEADER cannot withdraw the account.
    withdraw(l)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LEADER_SUCCESSOR_REQUIRED"));

    // 2. A LEADER finds a user by email, as a summary.
    JsonNode found =
        body(
            findByEmail(l, o)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(1))
                .andExpect(jsonPath("$.content.length()").value(1)));
    JsonNode summary = found.get("content").get(0);
    assertThat(summary.propertyNames()).containsExactlyInAnyOrder("userId", "displayName");
    assertThat(summary.get("userId").asString()).isEqualTo(o.userId().toString());
    assertThat(summary.get("displayName").asString()).isEqualTo("o");

    // 3. A MEMBER cannot.
    findByEmail(m, o).andExpect(status().isForbidden());

    // 4. A group outside the caller's view does not exist for the caller.
    mvc.perform(get("/api/v1/part-groups/" + p).with(bearer(o.accessToken())))
        .andExpect(status().isNotFound());

    // 5. A MEMBER sees the members of the own group.
    mvc.perform(get("/api/v1/part-groups/" + p + "/memberships").with(bearer(m.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page.totalElements").value(2))
        .andExpect(jsonPath("$.content.length()").value(2));

    // 6. ... but cannot manage it.
    mvc.perform(
            patch("/api/v1/part-groups/" + p)
                .with(bearer(m.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(auth.json(Map.of("name", "x"))))
        .andExpect(status().isForbidden());
  }

  @Test
  void withdrawalEndsMembershipsOrRequiresDeleteGroup() throws Exception {
    // The only member of a group deletes the group instead.
    Account k = auth.newAccount("k");
    org.createOrchestra(k, "S");
    withdraw(k)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("USE_DELETE_GROUP"));

    // A MEMBER withdraws; the membership ends with the account.
    Account l = auth.newAccount("l");
    Account m = auth.newAccount("m");
    UUID p = org.createOrchestra(l, "P");
    UUID membershipOfM = org.addMember(l, p, m.userId());
    withdraw(m).andExpect(status().isOk());
    mvc.perform(get("/api/v1/memberships/" + membershipOfM).with(bearer(l.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.membershipStatus").value("WITHDRAWN"));
    mvc.perform(get("/api/v1/part-groups/" + p + "/memberships").with(bearer(l.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content.length()").value(1))
        .andExpect(jsonPath("$.content[0].userId").value(l.userId().toString()));
  }

  @Test
  void viewScopeIsOwnLineageAndManagedSubtree() {
    Account c = auth.newAccount("c");
    Account l1 = auth.newAccount("l1");
    Account l2 = auth.newAccount("l2");
    Account k = auth.newAccount("k");
    Account m = auth.newAccount("m");
    UUID r = org.createOrchestra(c, "R");
    UUID p1 = org.createSubGroup(c, r, "P1", l1.userId());
    UUID s = org.createSubGroup(l1, p1, "S", k.userId());
    org.addMember(l1, p1, m.userId());
    UUID p2 = org.createSubGroup(c, r, "P2", l2.userId());

    assertThat(orgAccess.viewableGroupIds(l1.userId())).containsExactlyInAnyOrder(r, p1, s);
    assertThat(orgAccess.viewableGroupIds(m.userId())).containsExactlyInAnyOrder(r, p1);
    assertThat(orgAccess.viewableGroupIds(c.userId())).containsExactlyInAnyOrder(r, p1, p2, s);
    assertThat(orgAccess.canView(m.userId(), p2)).isFalse();
    assertThat(orgAccess.canManage(l1.userId(), s)).isTrue();
    assertThat(orgAccess.canManage(l1.userId(), r)).isFalse();
    assertThat(orgAccess.isAnyLeader(k.userId())).isTrue();
    assertThat(orgAccess.isAnyLeader(m.userId())).isFalse();

    // A discarded group leaves every scope.
    org.deleteGroup(k, s);
    assertThat(orgAccess.viewableGroupIds(c.userId())).containsExactlyInAnyOrder(r, p1, p2);
    assertThat(orgAccess.canManage(c.userId(), s)).isFalse();
    assertThat(orgAccess.isAnyLeader(k.userId())).isFalse();
  }

  private ResultActions withdraw(Account caller) throws Exception {
    return mvc.perform(
        post("/api/v1/users/" + caller.userId() + "/withdraw").with(bearer(caller.accessToken())));
  }

  private ResultActions findByEmail(Account caller, Account target) throws Exception {
    return mvc.perform(
        get("/api/v1/users").param("email", target.email()).with(bearer(caller.accessToken())));
  }

  private JsonNode body(ResultActions result) throws Exception {
    return objectMapper.readTree(
        result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
  }
}
