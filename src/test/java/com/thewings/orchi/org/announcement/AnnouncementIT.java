package com.thewings.orchi.org.announcement;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-19 to AT-22: posting, listing, reading and deleting announcements. */
class AnnouncementIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Autowired JdbcTemplate jdbc;

  AuthFixtures auth;

  OrgFixtures org;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
  }

  /** AT-19: only a LEADER posts, and the group's members see the announcement. */
  @Test
  void leaderCreatesAnnouncement() throws Exception {
    Account l = auth.newAccount("l");
    Account m = auth.newAccount("m");
    UUID p = org.createOrchestra(l, "P");
    org.addMember(l, p, m.userId());

    // 1. A MEMBER cannot post.
    create(m, p, "연습 7시").andExpect(status().isForbidden());

    // 2. The LEADER posts.
    ResultActions created =
        create(l, p, "연습 7시")
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.authorId").value(l.userId().toString()))
            .andExpect(jsonPath("$.groupId").value(p.toString()))
            .andExpect(jsonPath("$.body").value("연습 7시"))
            .andExpect(jsonPath("$.createdAt").value(NOW.toString()));
    UUID announcementId = UUID.fromString(body(created).get("announcementId").asString());
    MockHttpServletResponse response = created.andReturn().getResponse();
    assertThat(response.getHeader("Location")).isEqualTo("/api/v1/announcements/" + announcementId);

    // 3. The MEMBER lists the group's announcements.
    listGroup(m, p)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content.length()").value(1))
        .andExpect(jsonPath("$.content[0].announcementId").value(announcementId.toString()))
        .andExpect(jsonPath("$.content[0].authorId").value(l.userId().toString()))
        .andExpect(jsonPath("$.content[0].groupId").value(p.toString()))
        .andExpect(jsonPath("$.content[0].body").value("연습 7시"))
        .andExpect(jsonPath("$.page.number").value(0))
        .andExpect(jsonPath("$.page.size").value(20))
        .andExpect(jsonPath("$.page.totalElements").value(1))
        .andExpect(jsonPath("$.page.totalPages").value(1));
  }

  /** AT-20: the feed holds the announcements of the own group and its ancestors, newest first. */
  @Test
  void userFeedHasOwnAndAncestorGroupsNewestFirst() throws Exception {
    Account c = auth.newAccount("c");
    Account l1 = auth.newAccount("l1");
    Account l2 = auth.newAccount("l2");
    Account m = auth.newAccount("m");
    UUID r = org.createOrchestra(c, "R");
    UUID p1 = org.createSubGroup(c, r, "P1", l1.userId());
    UUID p2 = org.createSubGroup(c, r, "P2", l2.userId());
    org.addMember(l1, p1, m.userId());
    UUID onR = createId(c, r, "R 공지");
    UUID onP2 = createId(l2, p2, "P2 공지");
    UUID onP1 = createId(l1, p1, "P1 공지");
    Instant oldest = NOW.minus(Duration.ofHours(2));
    setCreatedAt(onR, oldest);
    setCreatedAt(onP2, NOW.minus(Duration.ofHours(1)));

    // 1. M's feed: the own part and the orchestra, newest first; not the sibling part.
    feed(m, m.userId())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content.length()").value(2))
        .andExpect(jsonPath("$.content[0].announcementId").value(onP1.toString()))
        .andExpect(jsonPath("$.content[0].groupId").value(p1.toString()))
        .andExpect(jsonPath("$.content[0].createdAt").value(NOW.toString()))
        .andExpect(jsonPath("$.content[1].announcementId").value(onR.toString()))
        .andExpect(jsonPath("$.content[1].groupId").value(r.toString()))
        .andExpect(jsonPath("$.content[1].createdAt").value(oldest.toString()))
        .andExpect(jsonPath("$.page.totalElements").value(2));

    // 2. Another user's feed is not the caller's.
    feed(m, l1.userId()).andExpect(status().isForbidden());
  }

  /** AT-21: the author or a manager of the group deletes the row; nobody edits it. */
  @Test
  void onlyAuthorOrManagerDeletes() throws Exception {
    Account c = auth.newAccount("c");
    Account l = auth.newAccount("l");
    Account m = auth.newAccount("m");
    UUID r = org.createOrchestra(c, "R");
    UUID p = org.createSubGroup(c, r, "P", l.userId());
    org.addMember(l, p, m.userId());
    UUID n1 = createId(l, p, "N1");
    UUID n2 = createId(l, p, "N2");

    // 1. A MEMBER cannot delete.
    deleteOne(m, n1).andExpect(status().isForbidden());

    // 2. The author deletes.
    deleteOne(l, n1).andExpect(status().isNoContent());

    // 3. The conductor, a manager of the group, deletes another one.
    deleteOne(c, n2).andExpect(status().isNoContent());

    // 4. The deleted announcement is gone.
    getOne(l, n1).andExpect(status().isNotFound());
    assertThat(
            jdbc.queryForObject(
                "select count(*) from announcement where announcement_id in (?, ?)",
                Long.class,
                n1,
                n2))
        .isZero();

    // 5. Announcements cannot be edited.
    int patchStatus =
        mvc.perform(
                patch("/api/v1/announcements/" + n1)
                    .with(bearer(l.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of("body", "수정"))))
            .andReturn()
            .getResponse()
            .getStatus();
    assertThat(patchStatus).isIn(404, 405);
  }

  /** AT-22: an announcement outside the caller's tree does not exist for the caller. */
  @Test
  void outsiderGetsNotFound() throws Exception {
    Account l = auth.newAccount("l");
    Account o = auth.newAccount("o");
    UUID p = org.createOrchestra(l, "P");
    UUID n = createId(l, p, "N");
    org.createOrchestra(o, "O");

    // 1. Reading the announcement and the group's list.
    getOne(o, n).andExpect(status().isNotFound());
    listGroup(o, p).andExpect(status().isNotFound());

    // 2. Not found comes before forbidden for the writing operations too.
    deleteOne(o, n).andExpect(status().isNotFound());
    create(o, p, "공지").andExpect(status().isNotFound());
    getOne(l, n).andExpect(status().isOk());
  }

  /** The announcements of a discarded group are out of sight, also for a manager. */
  @Test
  void discardedGroupAnnouncementsAreNotFound() throws Exception {
    Account c = auth.newAccount("c");
    Account k = auth.newAccount("k");
    UUID r = org.createOrchestra(c, "R");
    UUID q = org.createSubGroup(c, r, "Q", k.userId());
    UUID n = createId(k, q, "Q 공지");
    getOne(c, n).andExpect(status().isOk());

    org.deleteGroup(k, q);

    getOne(c, n).andExpect(status().isNotFound());
    listGroup(c, q).andExpect(status().isNotFound());
    deleteOne(c, n).andExpect(status().isNotFound());
  }

  private ResultActions create(Account caller, UUID groupId, String text) throws Exception {
    return mvc.perform(
        post("/api/v1/part-groups/" + groupId + "/announcements")
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(Map.of("body", text))));
  }

  private UUID createId(Account caller, UUID groupId, String text) throws Exception {
    JsonNode created = body(create(caller, groupId, text).andExpect(status().isCreated()));
    return UUID.fromString(created.get("announcementId").asString());
  }

  private ResultActions listGroup(Account caller, UUID groupId) throws Exception {
    return mvc.perform(
        get("/api/v1/part-groups/" + groupId + "/announcements")
            .with(bearer(caller.accessToken())));
  }

  private ResultActions feed(Account caller, UUID userId) throws Exception {
    return mvc.perform(
        get("/api/v1/users/" + userId + "/announcements").with(bearer(caller.accessToken())));
  }

  private ResultActions getOne(Account caller, UUID announcementId) throws Exception {
    return mvc.perform(
        get("/api/v1/announcements/" + announcementId).with(bearer(caller.accessToken())));
  }

  private ResultActions deleteOne(Account caller, UUID announcementId) throws Exception {
    return mvc.perform(
        delete("/api/v1/announcements/" + announcementId).with(bearer(caller.accessToken())));
  }

  /** Moves the creation time of an announcement; the application clock stands still in tests. */
  private void setCreatedAt(UUID announcementId, Instant createdAt) {
    jdbc.update(
        "update announcement set created_at = ? where announcement_id = ?",
        OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC),
        announcementId);
  }

  private JsonNode body(ResultActions result) throws Exception {
    return objectMapper.readTree(
        result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
  }
}
