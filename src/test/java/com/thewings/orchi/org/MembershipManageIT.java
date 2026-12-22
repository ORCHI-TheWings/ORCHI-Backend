package com.thewings.orchi.org;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/** AT-16: adding, moving and removing members stays within the caller's managed subtree. */
class MembershipManageIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  AuthFixtures auth;

  @Test
  void addMoveRemoveRespectManagedSubtree() throws Exception {
    auth = new AuthFixtures(mvc, objectMapper);
    OrgFixtures org = new OrgFixtures(mvc, objectMapper);
    Account c = auth.newAccount("c");
    Account l1 = auth.newAccount("l1");
    Account l2 = auth.newAccount("l2");
    Account m = auth.newAccount("m");
    Account n = auth.newAccount("n");
    Account other = auth.newAccount("other");
    UUID r = org.createOrchestra(c, "R");
    UUID p1 = org.createSubGroup(c, r, "P1", l1.userId());
    UUID p2 = org.createSubGroup(c, r, "P2", l2.userId());
    UUID membershipOfM = org.addMember(l1, p1, m.userId());
    UUID l1Membership = org.membershipId(l1, p1);
    UUID r2 = org.createOrchestra(other, "R2");

    // 1. A part LEADER adds a user to the part.
    addMember(l1, p1, n)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.userId").value(n.userId().toString()))
        .andExpect(jsonPath("$.groupId").value(p1.toString()))
        .andExpect(jsonPath("$.rootGroupId").value(r.toString()))
        .andExpect(jsonPath("$.role").value("MEMBER"))
        .andExpect(jsonPath("$.membershipStatus").value("ACTIVE"));

    // 2. The same user again.
    addMember(l1, p1, n)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ALREADY_MEMBER"));

    // 3. Moving to a part the caller does not manage.
    move(l1, membershipOfM, p2).andExpect(status().isForbidden());

    // 4. The conductor moves between parts.
    move(c, membershipOfM, p2)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.membershipId").value(membershipOfM.toString()))
        .andExpect(jsonPath("$.groupId").value(p2.toString()))
        .andExpect(jsonPath("$.rootGroupId").value(r.toString()))
        .andExpect(jsonPath("$.role").value("MEMBER"));

    // 5. Moving to another orchestra.
    move(c, membershipOfM, r2)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REFERENCE"));

    // 6. The new part LEADER removes the member.
    remove(l2, membershipOfM)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.membershipId").value(membershipOfM.toString()))
        .andExpect(jsonPath("$.groupId").value(p2.toString()))
        .andExpect(jsonPath("$.membershipStatus").value("WITHDRAWN"));

    // 7. Removing a LEADER.
    remove(c, l1Membership)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("LEADER_SUCCESSOR_REQUIRED"));
  }

  private ResultActions addMember(Account caller, UUID groupId, Account user) throws Exception {
    return mvc.perform(
        post("/api/v1/part-groups/" + groupId + "/memberships")
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(auth.json(Map.of("userId", user.userId()))));
  }

  private ResultActions move(Account caller, UUID membershipId, UUID targetGroupId)
      throws Exception {
    return mvc.perform(
        post("/api/v1/memberships/" + membershipId + "/move")
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(auth.json(Map.of("targetGroupId", targetGroupId))));
  }

  private ResultActions remove(Account caller, UUID membershipId) throws Exception {
    return mvc.perform(
        post("/api/v1/memberships/" + membershipId + "/remove").with(bearer(caller.accessToken())));
  }
}
