package com.thewings.orci.notation.annotation;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-47: annotation listing, private isolation, own edit/delete, and shared delete rejection. */
class AnnotationReadIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
  }

  /**
   * AT-47: list returns all SHARED plus caller's PRIVATE only; another user's PRIVATE returns 404;
   * caller can read/patch/delete own PRIVATE; deleting a SHARED annotation as member returns 403.
   */
  @Test
  void listHasSharedAndOwnPrivateOnly() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member1 = auth.newAccount("member1");
    Account member2 = auth.newAccount("member2");

    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, part, member1.userId());
    org.addMember(leader, part, member2.userId());

    UUID scoreId = scores.createScore(leader, part, "S");
    UUID va = versions.createFirstDraft(leader, scoreId);

    // 2 SHARED annotations saved by L together with publishing VA.
    versions.saveEdits(
        leader,
        va,
        Map.of(
            "baseVersionStatus",
            "DRAFT",
            "annotations",
            Map.of("create", List.of(sharedMemo("포르테"), sharedMemo("크레센도")))));
    JsonNode sharedList =
        objectMapper.readTree(
            mvc.perform(
                    get("/api/v1/score-versions/" + va + "/annotations")
                        .with(bearer(leader.accessToken())))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    assertThat(sharedList).hasSize(2);
    final JsonNode shared1 = sharedList.get(0);
    final String shared1Id = shared1.get("annotationId").asString();
    final String shared2Id = sharedList.get(1).get("annotationId").asString();

    // M1 writes PRIVATE P1, M2 writes PRIVATE P2 on ACTIVE version VA.
    JsonNode p1 = createPrivate(member1, va, "크게");
    JsonNode p2 = createPrivate(member2, va, "M2 메모");
    String p1Id = p1.get("annotationId").asString();
    final String p2Id = p2.get("annotationId").asString();

    // 1. M1 lists VA annotations -> 3 items (shared1, shared2, p1), no p2.
    String listBody =
        mvc.perform(
                get("/api/v1/score-versions/" + va + "/annotations")
                    .with(bearer(member1.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode list = objectMapper.readTree(listBody);
    assertThat(list.isArray()).isTrue();
    List<String> returnedIds = new ArrayList<>();
    for (JsonNode item : list) {
      returnedIds.add(item.get("annotationId").asString());
    }
    assertThat(returnedIds).containsExactlyInAnyOrder(shared1Id, shared2Id, p1Id);
    assertThat(returnedIds).doesNotContain(p2Id);

    // 2. M1 gets M2's PRIVATE annotation P2 -> 404.
    mvc.perform(get("/api/v1/annotations/" + p2Id).with(bearer(member1.accessToken())))
        .andExpect(status().isNotFound());

    // 3. M1 gets own PRIVATE annotation P1 -> 200.
    String gotP1 =
        mvc.perform(get("/api/v1/annotations/" + p1Id).with(bearer(member1.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(objectMapper.readTree(gotP1)).isEqualTo(p1);

    // 4. M1 patches P1 with {"contentPayload":{"text":"작게"}} -> 200, text updated, other fields
    // kept.
    mvc.perform(
            patch("/api/v1/annotations/" + p1Id)
                .with(bearer(member1.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"contentPayload\":{\"text\":\"작게\"}}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.annotationId").value(p1Id))
        .andExpect(jsonPath("$.versionId").value(va.toString()))
        .andExpect(jsonPath("$.authorId").value(member1.userId().toString()))
        .andExpect(jsonPath("$.visibility").value("PRIVATE"))
        .andExpect(jsonPath("$.annotationType").value("MEMO"))
        .andExpect(jsonPath("$.sourcePosition.page").value(0))
        .andExpect(jsonPath("$.contentPayload.text").value("작게"))
        .andExpect(jsonPath("$.detached").value(false));

    // Confirm persisted update on GET.
    mvc.perform(get("/api/v1/annotations/" + p1Id).with(bearer(member1.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.contentPayload.text").value("작게"));

    // 5. M1 deletes P1 -> 204, and P1 no longer exists.
    mvc.perform(delete("/api/v1/annotations/" + p1Id).with(bearer(member1.accessToken())))
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/v1/annotations/" + p1Id).with(bearer(member1.accessToken())))
        .andExpect(status().isNotFound());

    // 6. M1 tries to delete SHARED annotation shared1 -> 403; shared1 remains unchanged.
    mvc.perform(delete("/api/v1/annotations/" + shared1Id).with(bearer(member1.accessToken())))
        .andExpect(status().isForbidden());
    String shared1After =
        mvc.perform(get("/api/v1/annotations/" + shared1Id).with(bearer(member1.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(objectMapper.readTree(shared1After)).isEqualTo(shared1);

    // Other user's PRIVATE annotation returns 404 on PATCH and DELETE too (404 before 403).
    mvc.perform(
            patch("/api/v1/annotations/" + p2Id)
                .with(bearer(member1.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"contentPayload\":{\"text\":\"침범\"}}"))
        .andExpect(status().isNotFound());
    mvc.perform(delete("/api/v1/annotations/" + p2Id).with(bearer(member1.accessToken())))
        .andExpect(status().isNotFound());
  }

  private static Map<String, Object> sharedMemo(String text) {
    return Map.of(
        "annotationType",
        "MEMO",
        "sourcePosition",
        Map.of("page", 0, "x", 1, "y", 2),
        "contentPayload",
        Map.of("text", text));
  }

  private JsonNode createPrivate(Account caller, UUID versionId, String text) throws Exception {
    String body =
        objectMapper.writeValueAsString(
            Map.of(
                "annotationType",
                "MEMO",
                "sourcePosition",
                Map.of("page", 0, "x", 1, "y", 2),
                "contentPayload",
                Map.of("text", text),
                "visibility",
                "PRIVATE"));
    String response =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/annotations")
                    .with(bearer(caller.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    return objectMapper.readTree(response);
  }
}
