package com.thewings.orchi.org;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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

/** AT-15: a LEADER hands over the role before leaving; a group of one is deleted instead. */
class MembershipLeaveIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Test
  void leaderMustAssignSuccessorBeforeLeaving() throws Exception {
    AuthFixtures auth = new AuthFixtures(mvc, objectMapper);
    OrgFixtures org = new OrgFixtures(mvc, objectMapper);
    Account l = auth.newAccount("l");
    Account m = auth.newAccount("m");
    Account k = auth.newAccount("k");
    UUID p = org.createOrchestra(l, "P");
    UUID membershipOfM = org.addMember(l, p, m.userId());
    UUID membershipOfL = org.membershipId(l, p);
    UUID s = org.createOrchestra(k, "S");
    UUID membershipOfK = org.membershipId(k, s);

    // 1. The LEADER of a group with another member.
    leave(l, membershipOfL)
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("LEADER_SUCCESSOR_REQUIRED"));

    // 2. The only member of a group.
    leave(k, membershipOfK)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("USE_DELETE_GROUP"));

    // 3. Handing over the LEADER role.
    mvc.perform(
            post("/api/v1/part-groups/" + p + "/assign-leader")
                .with(bearer(l.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(auth.json(Map.of("membershipId", membershipOfM))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.groupId").value(p.toString()))
        .andExpect(jsonPath("$.groupStatus").value("ACTIVE"));
    membership(l, membershipOfM).andExpect(jsonPath("$.role").value("LEADER"));
    membership(l, membershipOfL)
        .andExpect(jsonPath("$.role").value("MEMBER"))
        .andExpect(jsonPath("$.membershipStatus").value("ACTIVE"));

    // 4. The former LEADER leaves.
    leave(l, membershipOfL)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.membershipId").value(membershipOfL.toString()))
        .andExpect(jsonPath("$.role").value("MEMBER"))
        .andExpect(jsonPath("$.membershipStatus").value("WITHDRAWN"));
    membership(m, membershipOfM)
        .andExpect(jsonPath("$.role").value("LEADER"))
        .andExpect(jsonPath("$.membershipStatus").value("ACTIVE"));
  }

  private ResultActions leave(Account caller, UUID membershipId) throws Exception {
    return mvc.perform(
        post("/api/v1/memberships/" + membershipId + "/leave").with(bearer(caller.accessToken())));
  }

  private ResultActions membership(Account caller, UUID membershipId) throws Exception {
    return mvc.perform(
            get("/api/v1/memberships/" + membershipId).with(bearer(caller.accessToken())))
        .andExpect(status().isOk());
  }
}
