package com.thewings.orchi.org;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/** AT-17: only a group without sub-groups whose only member is its LEADER can be deleted. */
class DeleteGroupIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Test
  void deleteGroupOnlyForSingleMemberLeafGroup() throws Exception {
    AuthFixtures auth = new AuthFixtures(mvc, objectMapper);
    OrgFixtures org = new OrgFixtures(mvc, objectMapper);
    Account c = auth.newAccount("c");
    Account l = auth.newAccount("l");
    Account m = auth.newAccount("m");
    Account k = auth.newAccount("k");
    UUID r = org.createOrchestra(c, "R");
    UUID p = org.createSubGroup(c, r, "P", l.userId());
    org.addMember(l, p, m.userId());
    UUID q = org.createSubGroup(c, r, "Q", k.userId());
    UUID membershipOfK = org.membershipId(k, q);

    // 1. A group with sub-groups.
    deleteGroup(c, r)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("GROUP_HAS_SUBGROUPS"));

    // 2. A group with another member.
    deleteGroup(l, p)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("GROUP_HAS_OTHER_MEMBERS"));

    // 3. A group whose only member is its LEADER.
    deleteGroup(k, q)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.groupId").value(q.toString()))
        .andExpect(jsonPath("$.groupStatus").value("DISCARDED"));
    mvc.perform(get("/api/v1/memberships/" + membershipOfK).with(bearer(k.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.groupId").value(q.toString()))
        .andExpect(jsonPath("$.membershipStatus").value("WITHDRAWN"));

    // 4. The discarded group is out of sight.
    mvc.perform(get("/api/v1/part-groups/" + q).with(bearer(k.accessToken())))
        .andExpect(status().isNotFound());
  }

  private ResultActions deleteGroup(Account caller, UUID groupId) throws Exception {
    return mvc.perform(
        post("/api/v1/part-groups/" + groupId + "/delete-group")
            .with(bearer(caller.accessToken())));
  }
}
