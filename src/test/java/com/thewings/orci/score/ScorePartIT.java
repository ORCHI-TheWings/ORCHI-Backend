package com.thewings.orci.score;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-27: parts of a score and the instrument they refer to. */
class ScorePartIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Autowired JdbcTemplate jdbc;

  @Autowired PlatformTransactionManager txManager;

  AuthFixtures auth;

  OrgFixtures org;

  ScoreFixtures scores;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
  }

  /** AT-27: a part refers to a seeded instrument or to none. */
  @Test
  void partCreationValidatesInstrument() throws Exception {
    Account c = auth.newAccount("c");
    Account l = auth.newAccount("l");
    UUID r = org.createOrchestra(c, "R");
    UUID p = org.createSubGroup(c, r, "P", l.userId());
    UUID s = scores.createScore(l, p, "1악장");
    UUID i = scores.firstInstrumentId(l);
    UUID z = Ids.next();

    // 1. An instrument that does not exist.
    create(l, s, "{\"partName\":\"1st\",\"instrumentId\":\"" + z + "\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REFERENCE"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/invalid-reference"));

    // 2. A seeded instrument.
    ResultActions first =
        create(l, s, "{\"partName\":\"1st\",\"instrumentId\":\"" + i + "\"}")
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.scoreId").value(s.toString()))
            .andExpect(jsonPath("$.instrumentId").value(i.toString()))
            .andExpect(jsonPath("$.partName").value("1st"));
    UUID firstId = UUID.fromString(body(first).get("scorePartId").asString());
    assertThat(first.andReturn().getResponse().getHeader("Location"))
        .isEqualTo("/api/v1/score-parts/" + firstId);

    // 3. No instrument.
    ResultActions second =
        create(l, s, "{\"partName\":\"2nd\"}")
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.instrumentId").doesNotExist())
            .andExpect(jsonPath("$.partName").value("2nd"));
    UUID secondId = UUID.fromString(body(second).get("scorePartId").asString());

    // 4. The list is a plain array of both parts, oldest first.
    JsonNode list = body(list(l, s).andExpect(status().isOk()));
    assertThat(list.isArray()).isTrue();
    assertThat(list.size()).isEqualTo(2);
    assertThat(list.get(0).get("scorePartId").asString()).isEqualTo(firstId.toString());
    assertThat(list.get(1).get("scorePartId").asString()).isEqualTo(secondId.toString());

    // 5. Renaming keeps the instrument.
    update(l, firstId, "{\"partName\":\"First\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.scorePartId").value(firstId.toString()))
        .andExpect(jsonPath("$.partName").value("First"))
        .andExpect(jsonPath("$.instrumentId").value(i.toString()));
    getOne(l, firstId).andExpect(status().isOk()).andExpect(jsonPath("$.partName").value("First"));
  }

  /** An explicit {@code instrumentId: null} removes the instrument; an unknown one is rejected. */
  @Test
  void patchSetsAndRemovesInstrument() throws Exception {
    Account l = auth.newAccount("l");
    UUID p = org.createOrchestra(l, "P");
    UUID s = scores.createScore(l, p, "1악장");
    UUID i = scores.firstInstrumentId(l);
    UUID sp = scores.createScorePart(l, s, "1st", i);

    update(l, sp, "{\"instrumentId\":null}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.instrumentId").doesNotExist())
        .andExpect(jsonPath("$.partName").value("1st"));
    update(l, sp, "{\"instrumentId\":\"" + Ids.next() + "\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REFERENCE"));
    getOne(l, sp).andExpect(jsonPath("$.instrumentId").doesNotExist());
    update(l, sp, "{\"instrumentId\":\"" + i + "\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.instrumentId").value(i.toString()));
    update(l, sp, "{\"partName\":\" \"}").andExpect(status().isBadRequest());
  }

  /** One score has one part per name, whitespace around it aside; another score may reuse it. */
  @Test
  void partNamesAreUniqueInAScore() throws Exception {
    Account l = auth.newAccount("l");
    UUID p = org.createOrchestra(l, "P");
    UUID s = scores.createScore(l, p, "1악장");

    create(l, s, "{\"partName\":\" 플루트 1st \"}")
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.partName").value("플루트 1st"));
    for (String name : List.of("플루트 1st", "플루트 1st ", "\\t플루트 1st")) {
      create(l, s, "{\"partName\":\"" + name + "\"}")
          .andExpect(status().isConflict())
          .andExpect(jsonPath("$.code").value("PART_NAME_DUPLICATED"))
          .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/part-name-duplicated"));
    }
    list(l, s).andExpect(jsonPath("$.length()").value(1));

    UUID other = scores.createScore(l, p, "2악장");
    create(l, other, "{\"partName\":\"플루트 1st\"}").andExpect(status().isCreated());
  }

  /** A name has 1 to 100 characters, not counting the whitespace around it. */
  @Test
  void partNameLengthIsValidated() throws Exception {
    Account l = auth.newAccount("l");
    UUID p = org.createOrchestra(l, "P");
    UUID s = scores.createScore(l, p, "1악장");
    UUID sp = scores.createScorePart(l, s, "1st");
    String longest = "가".repeat(100);

    // U+3000 is whitespace too, so a name of nothing else is blank.
    for (String name : List.of("\u3000", longest + "가")) {
      create(l, s, "{\"partName\":\"" + name + "\"}").andExpect(status().isBadRequest());
      update(l, sp, "{\"partName\":\"" + name + "\"}").andExpect(status().isBadRequest());
    }
    create(l, s, "{\"partName\":\" " + longest + " \"}")
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.partName").value(longest));
    String otherLongest = "나".repeat(100);
    update(l, sp, "{\"partName\":\" " + otherLongest + " \"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.partName").value(otherLongest));
  }

  /** Renaming follows the same rule, but a part may be sent the name it already has. */
  @Test
  void renamingToAnotherPartsNameIsRejected() throws Exception {
    Account l = auth.newAccount("l");
    UUID p = org.createOrchestra(l, "P");
    UUID s = scores.createScore(l, p, "1악장");
    UUID i = scores.firstInstrumentId(l);
    scores.createScorePart(l, s, "1st");
    UUID second = scores.createScorePart(l, s, "2nd");

    update(l, second, "{\"partName\":\"1st \",\"instrumentId\":\"" + i + "\"}")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PART_NAME_DUPLICATED"));
    getOne(l, second)
        .andExpect(jsonPath("$.partName").value("2nd"))
        .andExpect(jsonPath("$.instrumentId").doesNotExist());

    update(l, second, "{\"partName\":\" 2nd\",\"instrumentId\":\"" + i + "\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.partName").value("2nd"))
        .andExpect(jsonPath("$.instrumentId").value(i.toString()));
  }

  /** A name that another request takes between the check and the write is the same conflict. */
  @Test
  void nameTakenByConcurrentRequestIsRejected() throws Exception {
    Account l = auth.newAccount("l");
    UUID p = org.createOrchestra(l, "P");
    UUID s = scores.createScore(l, p, "1악장");
    UUID sp = scores.createScorePart(l, s, "1st");

    whileNameIsBeingTaken(s, "2nd", () -> create(l, s, "{\"partName\":\"2nd\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PART_NAME_DUPLICATED"));
    whileNameIsBeingTaken(s, "3rd", () -> update(l, sp, "{\"partName\":\"3rd\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("PART_NAME_DUPLICATED"));

    getOne(l, sp).andExpect(jsonPath("$.partName").value("1st"));
    list(l, s).andExpect(jsonPath("$.length()").value(3));
  }

  /** A MEMBER reads the parts of the group's scores but cannot add or change them. */
  @Test
  void membersReadButCannotWrite() throws Exception {
    Account l = auth.newAccount("l");
    Account m = auth.newAccount("m");
    UUID p = org.createOrchestra(l, "P");
    org.addMember(l, p, m.userId());
    UUID s = scores.createScore(l, p, "1악장");
    UUID sp = scores.createScorePart(l, s, "1st");

    list(m, s).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
    getOne(m, sp).andExpect(status().isOk()).andExpect(jsonPath("$.partName").value("1st"));
    create(m, s, "{\"partName\":\"2nd\"}").andExpect(status().isForbidden());
    update(m, sp, "{\"partName\":\"x\"}").andExpect(status().isForbidden());
    getOne(l, sp).andExpect(jsonPath("$.partName").value("1st"));
  }

  /**
   * Runs the request while another transaction has added a part with this name without committing,
   * and lets that transaction commit only once the request waits for it.
   */
  private ResultActions whileNameIsBeingTaken(
      UUID scoreId, String partName, Callable<ResultActions> request) throws Exception {
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<ResultActions> blocked =
          new TransactionTemplate(txManager)
              .execute(
                  transaction -> {
                    jdbc.update(
                        "INSERT INTO score_part (score_part_id, score_id, part_name)"
                            + " VALUES (?, ?, ?)",
                        Ids.next(),
                        scoreId,
                        partName);
                    Future<ResultActions> started = pool.submit(request);
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                    while (!isAnotherTransactionWaiting()) {
                      assertThat(System.nanoTime())
                          .as("the request waits for the uncommitted part")
                          .isLessThan(deadline);
                    }
                    return started;
                  });
      return blocked.get(15, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
  }

  /** Reports whether a transaction waits for the end of the current one. */
  private boolean isAnotherTransactionWaiting() {
    return jdbc.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE NOT granted AND locktype = 'transactionid'"
            + " AND transactionid = pg_current_xact_id()::xid)",
        Boolean.class);
  }

  private ResultActions create(Account caller, UUID scoreId, String json) throws Exception {
    return mvc.perform(
        post("/api/v1/scores/" + scoreId + "/score-parts")
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(json));
  }

  private ResultActions update(Account caller, UUID scorePartId, String json) throws Exception {
    return mvc.perform(
        patch("/api/v1/score-parts/" + scorePartId)
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(json));
  }

  private ResultActions list(Account caller, UUID scoreId) throws Exception {
    return mvc.perform(
        get("/api/v1/scores/" + scoreId + "/score-parts").with(bearer(caller.accessToken())));
  }

  private ResultActions getOne(Account caller, UUID scorePartId) throws Exception {
    return mvc.perform(
        get("/api/v1/score-parts/" + scorePartId).with(bearer(caller.accessToken())));
  }

  private JsonNode body(ResultActions result) throws Exception {
    return objectMapper.readTree(
        result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
  }
}
