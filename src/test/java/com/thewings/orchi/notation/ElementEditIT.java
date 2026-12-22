package com.thewings.orchi.notation;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.json.JsonPayloads;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.score.ScoreVersionRepository;
import com.thewings.orchi.score.ScoreVersionTestHelper;
import com.thewings.orchi.score.VersionStatus;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.RecognitionFixtures;
import com.thewings.orchi.support.RecognitionFixtures.ElementSpec;
import com.thewings.orchi.support.RecognitionFixtures.MeasureSpec;
import com.thewings.orchi.support.RecognitionFixtures.Result;
import com.thewings.orchi.support.RecognitionFixtures.Spec;
import com.thewings.orchi.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-40, AT-42, AT-43: musical element writes obey recognizing guard, symbol-only creation, draft
 * correction/deletion rules and concurrent publish serialization.
 */
class ElementEditIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired ScoreVersionRepository scoreVersions;
  @Autowired JobService jobService;
  @Autowired JsonPayloads jsonPayloads;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;
  RecognitionFixtures recognition;
  NotationTestHelper helper;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    recognition = new RecognitionFixtures(measures, elements, jobService, jsonPayloads);
    helper = new NotationTestHelper(mvc, objectMapper);
  }

  /**
   * AT-40: POST, PATCH and DELETE on elements are all rejected with 409 VERSION_NOT_READY while
   * recognition is still QUEUED (readiness = RECOGNIZING), leaving element rows untouched.
   */
  @Test
  void writesRejectedWhileRecognizing() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID sp1 = scores.createScorePart(leader, scoreId, "1st");
    UUID versionId = versions.createFirstDraft(leader, scoreId);

    // Register a file so RECOGNITION job is QUEUED and readiness is RECOGNIZING.
    helper.uploadAndRegisterPng(leader, versionId);

    // Pre-seed M1 and SYMBOL element E1 without completing the recognition job.
    Result seeded =
        recognition.seedMeasuresAndElements(
            versionId,
            Spec.of(
                MeasureSpec.of(
                    sp1,
                    "m-0-1",
                    "1",
                    1,
                    ElementSpec.symbol(
                        "e-0-1-1", 0.5, Map.of("kind", "accent"), RecognitionStatus.RECOGNIZED))));
    UUID measureId = seeded.measures().get(0).getId();
    UUID elementId = seeded.elements().get(0).getId();

    mvc.perform(get("/api/v1/score-versions/" + versionId).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.readiness").value("RECOGNIZING"));

    List<ElementSnapshot> before = snapshotElements(versionId);

    // 1. POST SYMBOL -> 409 VERSION_NOT_READY.
    mvc.perform(
            post("/api/v1/measures/" + measureId + "/music-elements")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"elementType\":\"SYMBOL\",\"beatOffset\":1.0,\"duration\":0,"
                        + "\"valuePayload\":{\"kind\":\"fermata\"},"
                        + "\"sourcePosition\":{\"page\":0,\"x\":1,\"y\":2}}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_NOT_READY"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/version-not-ready"));

    // 2. PATCH E1 -> 409 VERSION_NOT_READY.
    mvc.perform(
            patch("/api/v1/music-elements/" + elementId)
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"valuePayload\":{\"kind\":\"marcato\"}}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_NOT_READY"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/version-not-ready"));

    // 3. DELETE E1 -> 409 VERSION_NOT_READY.
    mvc.perform(delete("/api/v1/music-elements/" + elementId).with(bearer(leader.accessToken())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("VERSION_NOT_READY"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/version-not-ready"));

    // Element rows are completely unchanged.
    assertThat(snapshotElements(versionId)).isEqualTo(before);
  }

  /**
   * AT-42: only SYMBOL elements can be created (NOTE -> 400); created SYMBOL receives usr-{UUIDv7}
   * stableKey and USER_ADDED recognitionStatus.
   */
  @Test
  void onlySymbolsCanBeAdded() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID sp1 = scores.createScorePart(leader, scoreId, "1st");
    UUID versionId = versions.createFirstDraft(leader, scoreId);

    Result seeded =
        recognition.complete(
            versionId,
            Spec.of(
                MeasureSpec.of(
                    sp1,
                    "m-0-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-0-1-1",
                        0.0,
                        1.0,
                        Map.of("pitch", "C4"),
                        RecognitionStatus.RECOGNIZED))));
    UUID measureId = seeded.measures().get(0).getId();
    List<ElementSnapshot> before = snapshotElements(versionId);

    // 1. elementType: "NOTE" -> 400.
    mvc.perform(
            post("/api/v1/measures/" + measureId + "/music-elements")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"elementType\":\"NOTE\",\"beatOffset\":1.5,\"duration\":1.0,"
                        + "\"valuePayload\":{\"pitch\":\"D4\"},"
                        + "\"sourcePosition\":{\"page\":0,\"x\":10,\"y\":20}}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("elementType"));
    assertThat(snapshotElements(versionId)).isEqualTo(before);

    // 2. elementType: "SYMBOL" -> 201 with Location, usr-{UUIDv7} stableKey, USER_ADDED.
    String createdBody =
        mvc.perform(
                post("/api/v1/measures/" + measureId + "/music-elements")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"elementType\":\"SYMBOL\",\"beatOffset\":1.5,\"duration\":0,"
                            + "\"valuePayload\":{\"kind\":\"accent\"},"
                            + "\"sourcePosition\":{\"page\":0,\"x\":10,\"y\":20}}"))
            .andExpect(status().isCreated())
            .andExpect(header().exists("Location"))
            .andExpect(jsonPath("$.measureId").value(measureId.toString()))
            .andExpect(jsonPath("$.elementType").value("SYMBOL"))
            .andExpect(jsonPath("$.beatOffset").value(1.5))
            .andExpect(jsonPath("$.duration").value(0.0))
            .andExpect(jsonPath("$.valuePayload.kind").value("accent"))
            .andExpect(jsonPath("$.sourcePosition.page").value(0))
            .andExpect(jsonPath("$.sourcePosition.x").value(10))
            .andExpect(jsonPath("$.sourcePosition.y").value(20))
            .andExpect(jsonPath("$.recognitionStatus").value("USER_ADDED"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);

    JsonNode created = objectMapper.readTree(createdBody);
    UUID createdId = UUID.fromString(created.get("elementId").asString());
    String stableKey = created.get("stableKey").asString();
    assertThat(stableKey).startsWith("usr-");
    UUID keyUuid = UUID.fromString(stableKey.substring("usr-".length()));
    assertThat(keyUuid.version()).isEqualTo(7);

    // Persisted row matches via GET.
    mvc.perform(get("/api/v1/music-elements/" + createdId).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.elementId").value(createdId.toString()))
        .andExpect(jsonPath("$.stableKey").value(stableKey))
        .andExpect(jsonPath("$.recognitionStatus").value("USER_ADDED"));
  }

  /**
   * AT-43: draft PATCH sets CORRECTED, DELETE rejects NOTE with 409 NOT_SYMBOL and deletes SYMBOL,
   * active version PATCH returns 409 NOT_DRAFT, non-author manager gets 403, and concurrent PATCH +
   * publish always keeps HTTP response and DB state consistent.
   */
  @Test
  void correctAndDeleteFollowDraftRules() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID sp1 = scores.createScorePart(leader, scoreId, "1st");

    // Active version VA authored by L, containing a NOTE and a SYMBOL (EA).
    UUID va = versions.createFirstDraft(leader, scoreId);
    Result vaSeeded =
        recognition.complete(
            va,
            Spec.of(
                MeasureSpec.of(
                    sp1,
                    "m-0-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-0-1-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED),
                    ElementSpec.symbol(
                        "e-0-1-2", 1.0, Map.of("kind", "accent"), RecognitionStatus.RECOGNIZED))));
    final UUID eaId = vaSeeded.elements().get(1).getId();
    versions.publish(leader, va);

    // Derived draft V authored by L (READY), copying VA's NOTE (EN) and SYMBOL (ES).
    UUID v = versions.deriveDraft(leader, scoreId, va);
    List<MusicElement> draftElements = elements.findByVersionId(v);
    UUID enId =
        draftElements.stream()
            .filter(e -> e.getElementType() == ElementType.NOTE)
            .findFirst()
            .orElseThrow()
            .getId();
    UUID esId =
        draftElements.stream()
            .filter(e -> e.getElementType() == ElementType.SYMBOL)
            .findFirst()
            .orElseThrow()
            .getId();

    // 1. L PATCH EN {"valuePayload":{"pitch":"A4"}} -> 200, CORRECTED, valuePayload updated.
    mvc.perform(
            patch("/api/v1/music-elements/" + enId)
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"valuePayload\":{\"pitch\":\"A4\"}}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.elementId").value(enId.toString()))
        .andExpect(jsonPath("$.recognitionStatus").value("CORRECTED"))
        .andExpect(jsonPath("$.valuePayload.pitch").value("A4"))
        .andExpect(jsonPath("$.beatOffset").value(0.0))
        .andExpect(jsonPath("$.duration").value(1.0));

    ElementSnapshot enAfterPatch1 = snapshotOf(elements.findById(enId).orElseThrow());

    // 2. L DELETE EN (NOTE) -> 409 NOT_SYMBOL; EN unchanged.
    mvc.perform(delete("/api/v1/music-elements/" + enId).with(bearer(leader.accessToken())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_SYMBOL"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/not-symbol"));
    assertThat(snapshotOf(elements.findById(enId).orElseThrow())).isEqualTo(enAfterPatch1);

    // 3. L DELETE ES (SYMBOL) -> 204; row removed.
    mvc.perform(delete("/api/v1/music-elements/" + esId).with(bearer(leader.accessToken())))
        .andExpect(status().isNoContent());
    assertThat(elements.findById(esId)).isEmpty();
    mvc.perform(get("/api/v1/music-elements/" + esId).with(bearer(leader.accessToken())))
        .andExpect(status().isNotFound());

    // 4. L PATCH EA on active version VA -> 409 NOT_DRAFT; EA unchanged.
    ElementSnapshot eaBefore = snapshotOf(elements.findById(eaId).orElseThrow());
    mvc.perform(
            patch("/api/v1/music-elements/" + eaId)
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"valuePayload\":{\"kind\":\"tenuto\"}}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_DRAFT"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/not-draft"));
    assertThat(snapshotOf(elements.findById(eaId).orElseThrow())).isEqualTo(eaBefore);

    // 5. Other manager C PATCH EN -> 403; EN unchanged.
    mvc.perform(
            patch("/api/v1/music-elements/" + enId)
                .with(bearer(conductor.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"valuePayload\":{\"pitch\":\"C5\"}}"))
        .andExpect(status().isForbidden());
    assertThat(snapshotOf(elements.findById(enId).orElseThrow())).isEqualTo(enAfterPatch1);

    // 6. Concurrent L PATCH EN {"valuePayload":{"pitch":"B4"}} and C publish V (2 threads, latch).
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<MockHttpServletResponse> patchFuture =
          pool.submit(
              () -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mvc.perform(
                        patch("/api/v1/music-elements/" + enId)
                            .with(bearer(leader.accessToken()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"valuePayload\":{\"pitch\":\"B4\"}}"))
                    .andReturn()
                    .getResponse();
              });
      Future<MockHttpServletResponse> publishFuture =
          pool.submit(
              () -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mvc.perform(
                        post("/api/v1/score-versions/" + v + "/publish")
                            .with(bearer(conductor.accessToken())))
                    .andReturn()
                    .getResponse();
              });

      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      go.countDown();

      MockHttpServletResponse patchResponse = patchFuture.get(15, TimeUnit.SECONDS);
      MockHttpServletResponse publishResponse = publishFuture.get(15, TimeUnit.SECONDS);

      assertThat(publishResponse.getStatus()).isEqualTo(200);
      assertThat(scoreVersions.findById(v).orElseThrow().getVersionStatus())
          .isEqualTo(VersionStatus.ACTIVE);

      MusicElement finalEn = elements.findById(enId).orElseThrow();
      Map<String, Object> finalPayload = jsonPayloads.read(finalEn.getValuePayload());
      if (patchResponse.getStatus() == 200) {
        JsonNode patchBody =
            objectMapper.readTree(patchResponse.getContentAsString(StandardCharsets.UTF_8));
        assertThat(patchBody.get("elementId").asString()).isEqualTo(enId.toString());
        assertThat(patchBody.get("valuePayload").get("pitch").asString()).isEqualTo("B4");
        assertThat(patchBody.get("recognitionStatus").asString()).isEqualTo("CORRECTED");
        assertThat(finalPayload.get("pitch")).isEqualTo("B4");
        assertThat(finalEn.getRecognitionStatus()).isEqualTo(RecognitionStatus.CORRECTED);
      } else {
        assertThat(patchResponse.getStatus()).isEqualTo(409);
        JsonNode problem =
            objectMapper.readTree(patchResponse.getContentAsString(StandardCharsets.UTF_8));
        assertThat(problem.get("code").asString()).isEqualTo("NOT_DRAFT");
        assertThat(finalPayload.get("pitch")).isEqualTo("A4");
      }
    } finally {
      pool.shutdownNow();
    }
  }

  /**
   * SG20: correcting a {@code USER_ADDED} symbol keeps {@code recognitionStatus = USER_ADDED},
   * while correcting recognized or uncertain elements transitions them to {@code CORRECTED}.
   */
  @Test
  void correctingUserAddedSymbolKeepsUserAddedStatus() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID sp1 = scores.createScorePart(leader, scoreId, "1st");
    UUID versionId = versions.createFirstDraft(leader, scoreId);

    Result seeded =
        recognition.complete(
            versionId,
            Spec.of(
                MeasureSpec.of(
                    sp1,
                    "m-0-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-0-1-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.UNCERTAIN))));
    UUID measureId = seeded.measures().get(0).getId();
    final UUID uncertainNoteId = seeded.elements().get(0).getId();

    // Add a SYMBOL (USER_ADDED), then PATCH its payload, beatOffset and duration.
    String createdBody =
        mvc.perform(
                post("/api/v1/measures/" + measureId + "/music-elements")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"elementType\":\"SYMBOL\",\"beatOffset\":1.0,\"duration\":0,"
                            + "\"valuePayload\":{\"kind\":\"accent\"},"
                            + "\"sourcePosition\":{\"page\":0,\"x\":10,\"y\":20}}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.recognitionStatus").value("USER_ADDED"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    UUID userSymbolId =
        UUID.fromString(objectMapper.readTree(createdBody).get("elementId").asString());

    mvc.perform(
            patch("/api/v1/music-elements/" + userSymbolId)
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"valuePayload\":{\"kind\":\"marcato\"},"
                        + "\"beatOffset\":2.0,\"duration\":0.5}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.elementId").value(userSymbolId.toString()))
        .andExpect(jsonPath("$.valuePayload.kind").value("marcato"))
        .andExpect(jsonPath("$.beatOffset").value(2.0))
        .andExpect(jsonPath("$.duration").value(0.5))
        .andExpect(jsonPath("$.recognitionStatus").value("USER_ADDED"));

    MusicElement updatedSymbol = elements.findById(userSymbolId).orElseThrow();
    assertThat(updatedSymbol.getRecognitionStatus()).isEqualTo(RecognitionStatus.USER_ADDED);
    assertThat(jsonPayloads.read(updatedSymbol.getValuePayload()))
        .isEqualTo(Map.of("kind", "marcato"));
    assertThat(updatedSymbol.getBeatOffset()).isEqualTo(2.0);
    assertThat(updatedSymbol.getDuration()).isEqualTo(0.5);

    // Non-USER_ADDED element still transitions to CORRECTED.
    mvc.perform(
            patch("/api/v1/music-elements/" + uncertainNoteId)
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"beatOffset\":0.25}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.recognitionStatus").value("CORRECTED"))
        .andExpect(jsonPath("$.beatOffset").value(0.25));
    assertThat(elements.findById(uncertainNoteId).orElseThrow().getRecognitionStatus())
        .isEqualTo(RecognitionStatus.CORRECTED);
  }

  /**
   * SG21: PATCH with no updatable field ({@code {}} or all fields {@code null}) returns {@code 400
   * application/problem+json} with {@code errors[]} and leaves the element completely unchanged.
   */
  @Test
  void emptyPatchRejectedWithValidationErrors() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    UUID scoreId = scores.createScore(leader, part, "S");
    UUID sp1 = scores.createScorePart(leader, scoreId, "1st");
    UUID versionId = versions.createFirstDraft(leader, scoreId);

    Result seeded =
        recognition.complete(
            versionId,
            Spec.of(
                MeasureSpec.of(
                    sp1,
                    "m-0-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-0-1-1", 0.5, 1.0, Map.of("pitch", "G4"), RecognitionStatus.UNCERTAIN))));
    UUID elementId = seeded.elements().get(0).getId();
    ElementSnapshot before = snapshotOf(elements.findById(elementId).orElseThrow());

    // 1. Empty JSON object {}.
    mvc.perform(
            patch("/api/v1/music-elements/" + elementId)
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors").isArray())
        .andExpect(jsonPath("$.errors.length()").value(1))
        .andExpect(jsonPath("$.errors[0].field").isString())
        .andExpect(jsonPath("$.errors[0].message").isString());
    assertThat(snapshotOf(elements.findById(elementId).orElseThrow())).isEqualTo(before);

    // 2. All fields explicitly null.
    mvc.perform(
            patch("/api/v1/music-elements/" + elementId)
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"valuePayload\":null,\"beatOffset\":null,\"duration\":null}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors").isArray())
        .andExpect(jsonPath("$.errors.length()").value(1))
        .andExpect(jsonPath("$.errors[0].field").isString())
        .andExpect(jsonPath("$.errors[0].message").isString());
    assertThat(snapshotOf(elements.findById(elementId).orElseThrow())).isEqualTo(before);
  }

  private List<ElementSnapshot> snapshotElements(UUID versionId) {
    return elements.findByVersionId(versionId).stream().map(this::snapshotOf).toList();
  }

  private ElementSnapshot snapshotOf(MusicElement element) {
    return new ElementSnapshot(
        element.getId(),
        element.getMeasureId(),
        element.getStableKey(),
        element.getElementType(),
        element.getBeatOffset(),
        element.getDuration(),
        jsonPayloads.read(element.getValuePayload()),
        jsonPayloads.read(element.getSourcePosition()),
        element.getRecognitionStatus());
  }

  private record ElementSnapshot(
      UUID elementId,
      UUID measureId,
      String stableKey,
      ElementType elementType,
      double beatOffset,
      double duration,
      Map<String, Object> valuePayload,
      Map<String, Object> sourcePosition,
      RecognitionStatus recognitionStatus) {}
}
