package com.thewings.orci.score;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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

/** AT-23, AT-25, AT-26 and AT-28: creating, listing, reading and changing scores. */
class ScoreIT extends IntegrationTestBase {

  private static final Map<String, Object> FIRST_MOVEMENT =
      Map.of("title", "1악장", "sourceType", "UPLOADED");

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  AuthFixtures auth;

  OrgFixtures org;

  ScoreFixtures scores;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
  }

  /** AT-23: the managers of a part create its scores; only the conductor the full score. */
  @Test
  void managersCreateScores() throws Exception {
    Account c = auth.newAccount("c");
    Account l = auth.newAccount("l");
    Account m = auth.newAccount("m");
    UUID r = org.createOrchestra(c, "R");
    UUID p = org.createSubGroup(c, r, "P", l.userId());
    org.addMember(l, p, m.userId());

    // 1. A MEMBER cannot create a score.
    create(m, p, FIRST_MOVEMENT).andExpect(status().isForbidden());

    // 2. The part leader and 3. the conductor can.
    for (Account manager : new Account[] {l, c}) {
      ResultActions created =
          create(manager, p, FIRST_MOVEMENT)
              .andExpect(status().isCreated())
              .andExpect(jsonPath("$.groupId").value(p.toString()))
              .andExpect(jsonPath("$.title").value("1악장"))
              .andExpect(jsonPath("$.sourceType").value("UPLOADED"));
      UUID scoreId = UUID.fromString(body(created).get("scoreId").asString());
      assertThat(created.andReturn().getResponse().getHeader("Location"))
          .isEqualTo("/api/v1/scores/" + scoreId);
      getScore(m, scoreId).andExpect(status().isOk());
    }

    // 4. A part leader cannot create a full score of the top group.
    create(l, r, FIRST_MOVEMENT).andExpect(status().isForbidden());
  }

  /** AT-25: the home list holds the scores of every group the caller may see. */
  @Test
  void userScoreListCoversViewableGroups() throws Exception {
    Account c = auth.newAccount("c");
    Account l1 = auth.newAccount("l1");
    Account l2 = auth.newAccount("l2");
    Account m = auth.newAccount("m");
    UUID r = org.createOrchestra(c, "R");
    UUID p1 = org.createSubGroup(c, r, "P1", l1.userId());
    UUID p2 = org.createSubGroup(c, r, "P2", l2.userId());
    org.addMember(l1, p1, m.userId());
    UUID sr = scores.createScore(c, r, "총보");
    UUID s1 = scores.createScore(l1, p1, "P1 악보");
    UUID s2 = scores.createScore(l2, p2, "P2 악보");
    Map<UUID, UUID> owners = Map.of(sr, r, s1, p1, s2, p2);
    Map<UUID, String> groupNames = Map.of(r, "R", p1, "P1", p2, "P2");

    // 1. M: the own part and the orchestra, each with its owning group.
    JsonNode ofM = body(home(m, m.userId()).andExpect(status().isOk()));
    assertThat(scoreIds(ofM)).containsExactlyInAnyOrder(sr, s1);
    assertThat(ofM.get("page").get("totalElements").asLong()).isEqualTo(2);
    for (JsonNode item : ofM.get("content")) {
      UUID owner = owners.get(UUID.fromString(item.get("scoreId").asString()));
      assertThat(item.propertyNames())
          .containsExactlyInAnyOrder("scoreId", "groupId", "title", "sourceType", "group");
      assertThat(item.get("groupId").asString()).isEqualTo(owner.toString());
      assertThat(item.get("group").propertyNames()).containsExactlyInAnyOrder("groupId", "name");
      assertThat(item.get("group").get("groupId").asString()).isEqualTo(owner.toString());
      assertThat(item.get("group").get("name").asString()).isEqualTo(groupNames.get(owner));
    }

    // 2. C: every group of the orchestra.
    JsonNode ofC = body(home(c, c.userId()).andExpect(status().isOk()));
    assertThat(scoreIds(ofC)).containsExactlyInAnyOrder(sr, s1, s2);

    // 3. L1: the own part and the orchestra, not the sibling part.
    JsonNode ofL1 = body(home(l1, l1.userId()).andExpect(status().isOk()));
    assertThat(scoreIds(ofL1)).containsExactlyInAnyOrder(sr, s1);

    // 4. Another user's home list is not the caller's.
    home(m, c.userId()).andExpect(status().isForbidden());
  }

  /** AT-26: a manager changes the title; nothing else changes. */
  @Test
  void patchChangesOnlyTitle() throws Exception {
    Account c = auth.newAccount("c");
    Account l = auth.newAccount("l");
    Account m = auth.newAccount("m");
    UUID r = org.createOrchestra(c, "R");
    UUID p = org.createSubGroup(c, r, "P", l.userId());
    org.addMember(l, p, m.userId());
    UUID s = scores.createScore(l, p, "원래 제목");

    // 1. The LEADER changes the title; sourceType stays.
    update(l, s, Map.of("title", "새 제목", "sourceType", "PROVIDED"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.scoreId").value(s.toString()))
        .andExpect(jsonPath("$.groupId").value(p.toString()))
        .andExpect(jsonPath("$.title").value("새 제목"))
        .andExpect(jsonPath("$.sourceType").value("UPLOADED"));
    getScore(m, s)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.title").value("새 제목"))
        .andExpect(jsonPath("$.sourceType").value("UPLOADED"));

    // 2. A MEMBER cannot change the score.
    update(m, s, Map.of("title", "x")).andExpect(status().isForbidden());
    getScore(m, s).andExpect(jsonPath("$.title").value("새 제목"));

    // 3. A score cannot be deleted.
    int deleteStatus =
        mvc.perform(delete("/api/v1/scores/" + s).with(bearer(l.accessToken())))
            .andReturn()
            .getResponse()
            .getStatus();
    assertThat(deleteStatus).isIn(404, 405);
    getScore(l, s).andExpect(status().isOk());
  }

  /** Apps that still send the removed {@code songTitle} keep working; the field is ignored. */
  @Test
  void removedSongTitleIsIgnored() throws Exception {
    Account l = auth.newAccount("l");
    UUID p = org.createOrchestra(l, "P");
    Map<String, Object> oldBody = new HashMap<>(FIRST_MOVEMENT);
    oldBody.put("songTitle", "교향곡");

    JsonNode created = body(create(l, p, oldBody).andExpect(status().isCreated()));
    assertThat(created.propertyNames())
        .containsExactlyInAnyOrder("scoreId", "groupId", "title", "sourceType");
    UUID s = UUID.fromString(created.get("scoreId").asString());

    JsonNode updated = body(update(l, s, Map.of("songTitle", "새 곡")).andExpect(status().isOk()));
    assertThat(updated).isEqualTo(created);
  }

  /** AT-28: a score and its parts outside the caller's tree do not exist for the caller. */
  @Test
  void outsiderGetsNotFound() throws Exception {
    Account l = auth.newAccount("l");
    Account o = auth.newAccount("o");
    UUID p = org.createOrchestra(l, "P");
    org.createOrchestra(o, "O");
    UUID s = scores.createScore(l, p, "1악장");
    UUID sp = scores.createScorePart(l, s, "1st");

    // 1. Reading the score, the group's scores and the part.
    getScore(o, s).andExpect(status().isNotFound());
    listGroup(o, p).andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/score-parts/" + sp).with(bearer(o.accessToken())))
        .andExpect(status().isNotFound());

    // 2. Not found comes before forbidden for the writing operations too.
    create(o, p, FIRST_MOVEMENT).andExpect(status().isNotFound());
    update(o, s, Map.of("title", "x")).andExpect(status().isNotFound());
    mvc.perform(
            post("/api/v1/scores/" + s + "/score-parts")
                .with(bearer(o.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"partName\":\"2nd\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(
            patch("/api/v1/score-parts/" + sp)
                .with(bearer(o.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"partName\":\"x\"}"))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/scores/" + s + "/score-parts").with(bearer(o.accessToken())))
        .andExpect(status().isNotFound());
    getScore(l, s).andExpect(status().isOk()).andExpect(jsonPath("$.title").value("1악장"));
    listGroup(l, p).andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(1));
  }

  /** The scores of a discarded group are out of sight, also for a manager of the tree. */
  @Test
  void discardedGroupScoresAreNotFound() throws Exception {
    Account c = auth.newAccount("c");
    Account k = auth.newAccount("k");
    UUID r = org.createOrchestra(c, "R");
    UUID q = org.createSubGroup(c, r, "Q", k.userId());
    UUID s = scores.createScore(k, q, "Q 악보");
    getScore(c, s).andExpect(status().isOk());

    org.deleteGroup(k, q);

    getScore(c, s).andExpect(status().isNotFound());
    listGroup(c, q).andExpect(status().isNotFound());
    update(c, s, Map.of("title", "x")).andExpect(status().isNotFound());
    assertThat(scoreIds(body(home(c, c.userId()).andExpect(status().isOk())))).doesNotContain(s);
  }

  /** Lists are pages of the requested size, newest score first. */
  @Test
  void groupListIsPagedNewestFirst() throws Exception {
    Account l = auth.newAccount("l");
    UUID p = org.createOrchestra(l, "P");
    UUID first = scores.createScore(l, p, "첫째");
    UUID second = scores.createScore(l, p, "둘째");
    UUID third = scores.createScore(l, p, "셋째");

    mvc.perform(
            get("/api/v1/part-groups/" + p + "/scores")
                .param("page", "0")
                .param("size", "2")
                .with(bearer(l.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content.length()").value(2))
        .andExpect(jsonPath("$.content[0].scoreId").value(third.toString()))
        .andExpect(jsonPath("$.content[1].scoreId").value(second.toString()))
        .andExpect(jsonPath("$.page.number").value(0))
        .andExpect(jsonPath("$.page.size").value(2))
        .andExpect(jsonPath("$.page.totalElements").value(3))
        .andExpect(jsonPath("$.page.totalPages").value(2));
    mvc.perform(
            get("/api/v1/users/" + l.userId() + "/scores")
                .param("page", "1")
                .param("size", "2")
                .with(bearer(l.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content.length()").value(1))
        .andExpect(jsonPath("$.content[0].scoreId").value(first.toString()))
        .andExpect(jsonPath("$.page.totalElements").value(3));
  }

  /** A blank title or an unknown source type is a validation failure. */
  @Test
  void createValidatesBody() throws Exception {
    Account l = auth.newAccount("l");
    UUID p = org.createOrchestra(l, "P");
    Map<String, Object> blankTitle = new HashMap<>(FIRST_MOVEMENT);
    blankTitle.put("title", " ");
    Map<String, Object> unknownSource = new HashMap<>(FIRST_MOVEMENT);
    unknownSource.put("sourceType", "SCANNED");

    create(l, p, blankTitle).andExpect(status().isBadRequest());
    create(l, p, unknownSource).andExpect(status().isBadRequest());
    listGroup(l, p).andExpect(jsonPath("$.page.totalElements").value(0));
  }

  private ResultActions create(Account caller, UUID groupId, Map<String, ?> body) throws Exception {
    return mvc.perform(
        post("/api/v1/part-groups/" + groupId + "/scores")
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body)));
  }

  private ResultActions update(Account caller, UUID scoreId, Map<String, ?> body) throws Exception {
    return mvc.perform(
        patch("/api/v1/scores/" + scoreId)
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(body)));
  }

  private ResultActions getScore(Account caller, UUID scoreId) throws Exception {
    return mvc.perform(get("/api/v1/scores/" + scoreId).with(bearer(caller.accessToken())));
  }

  private ResultActions listGroup(Account caller, UUID groupId) throws Exception {
    return mvc.perform(
        get("/api/v1/part-groups/" + groupId + "/scores").with(bearer(caller.accessToken())));
  }

  private ResultActions home(Account caller, UUID userId) throws Exception {
    return mvc.perform(
        get("/api/v1/users/" + userId + "/scores").with(bearer(caller.accessToken())));
  }

  private static List<UUID> scoreIds(JsonNode page) {
    List<UUID> ids = new ArrayList<>();
    for (JsonNode item : page.get("content")) {
      ids.add(UUID.fromString(item.get("scoreId").asString()));
    }
    return ids;
  }

  private JsonNode body(ResultActions result) throws Exception {
    return objectMapper.readTree(
        result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
  }
}
