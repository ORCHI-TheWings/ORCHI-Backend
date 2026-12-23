package com.thewings.orci.notation.editing;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.notation.RecognitionStatus;
import com.thewings.orci.score.ScoreVersionRepository;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.RecognitionFixtures;
import com.thewings.orci.support.RecognitionFixtures.ElementSpec;
import com.thewings.orci.support.RecognitionFixtures.MeasureSpec;
import com.thewings.orci.support.RecognitionFixtures.Result;
import com.thewings.orci.support.RecognitionFixtures.Spec;
import com.thewings.orci.support.ScoreFixtures;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-01 to AT-05 and AT-10: saving score edits publishes them as one version, all or nothing, for
 * managers holding the current version only, and keeps shared and private annotations.
 */
class ScoreEditSaveIT extends IntegrationTestBase {

  private static final Map<String, Object> POSITION = Map.of("page", 0, "x", 30, "y", 40);

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired ScoreVersionRepository scoreVersions;
  @Autowired JobService jobService;
  @Autowired JsonPayloads jsonPayloads;

  ScoreFixtures scores;
  ScoreVersionTestHelper versions;
  RecognitionFixtures recognition;

  Account conductor;
  Account leader;
  Account member;
  Account outsider;
  UUID partGroupId;

  @BeforeEach
  void setUp() {
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    recognition = new RecognitionFixtures(measures, elements, jobService, jsonPayloads);

    AuthFixtures auth = new AuthFixtures(mvc, objectMapper);
    conductor = auth.newAccount("conductor");
    leader = auth.newAccount("leader");
    member = auth.newAccount("member");
    outsider = auth.newAccount("outsider");

    OrgFixtures org = new OrgFixtures(mvc, objectMapper);
    UUID root = org.createOrchestra(conductor, "R");
    partGroupId = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, partGroupId, member.userId());
  }

  /** AT-01: one save applies every kind of edit to a new version and activates it. */
  @Test
  void savePublishesNewVersionWithAllEdits() throws Exception {
    Seeded v1 = activeVersion("S");
    final JsonNode measuresBefore = measuresOf(conductor, v1.versionId());
    final JsonNode elementsBefore = elementsOf(conductor, v1.versionId());

    JsonNode saved =
        saved(
            conductor,
            v1.versionId(),
            Map.of(
                "baseVersionStatus",
                "ACTIVE",
                "changeSummary",
                "지휘자 수정",
                "measures",
                List.of(measureEdit(v1.m1(), true), measureEdit(v1.m3(), false)),
                "musicElements",
                Map.of(
                    "create",
                    List.of(symbol(v1.m2(), "p")),
                    "update",
                    List.of(
                        Map.of("elementId", v1.e1(), "valuePayload", Map.of("pitch", "C#4")),
                        Map.of("elementId", v1.e2(), "valuePayload", Map.of("pitch", "D4"))),
                    "delete",
                    List.of(v1.s1()))));

    final UUID v2 = versionId(saved);
    assertThat(v2).isNotEqualTo(v1.versionId());
    assertThat(saved.get("versionStatus").asString()).isEqualTo("ACTIVE");
    assertThat(saved.get("baseVersionId").asString()).isEqualTo(v1.versionId().toString());
    assertThat(saved.get("createdBy").asString()).isEqualTo(conductor.userId().toString());
    assertThat(saved.get("publishedBy").asString()).isEqualTo(conductor.userId().toString());
    assertThat(saved.get("changeSummary").asString()).isEqualTo("지휘자 수정");
    assertThat(saved.get("uncertainElementCount").asInt()).isZero();

    assertThat(activeVersionId(member, v1.scoreId())).isEqualTo(v2);
    JsonNode newMeasures = measuresOf(member, v2);
    assertThat(newMeasures).hasSize(3);
    for (JsonNode before : measuresBefore) {
      String key = before.get("stableKey").asString();
      JsonNode after = byStableKey(newMeasures, key);
      assertThat(after.get("measureId")).isNotEqualTo(before.get("measureId"));
      assertThat(after.get("displayNumber")).isEqualTo(before.get("displayNumber"));
      assertThat(after.get("playOrder")).isEqualTo(before.get("playOrder"));
    }
    assertThat(byStableKey(newMeasures, "m-1").get("isExcluded").asBoolean()).isTrue();
    assertThat(byStableKey(newMeasures, "m-2").get("isExcluded").asBoolean()).isFalse();
    assertThat(byStableKey(newMeasures, "m-3").get("isExcluded").asBoolean()).isFalse();

    JsonNode newElements = elementsOf(member, v2);
    assertThat(newElements).hasSize(3);
    JsonNode e1 = byStableKey(newElements, "e1");
    assertThat(e1.get("measureId")).isEqualTo(byStableKey(newMeasures, "m-1").get("measureId"));
    assertThat(e1.get("valuePayload").get("pitch").asString()).isEqualTo("C#4");
    assertThat(e1.get("recognitionStatus").asString()).isEqualTo("CORRECTED");
    final JsonNode newM2Id = byStableKey(newMeasures, "m-2").get("measureId");
    JsonNode e2 = byStableKey(newElements, "e2");
    assertThat(e2.get("measureId")).isEqualTo(newM2Id);
    assertThat(e2.get("valuePayload").get("pitch").asString()).isEqualTo("D4");
    assertThat(e2.get("recognitionStatus").asString()).isEqualTo("CORRECTED");
    List<JsonNode> added = userAdded(newElements);
    assertThat(added).hasSize(1);
    assertThat(added.get(0).get("measureId")).isEqualTo(newM2Id);
    String addedKey = added.get(0).get("stableKey").asString();
    assertThat(addedKey).startsWith("usr-");
    assertThat(UUID.fromString(addedKey.substring("usr-".length())).version()).isEqualTo(7);
    assertThat(added.get(0).get("elementType").asString()).isEqualTo("SYMBOL");
    assertThat(added.get(0).get("valuePayload").get("symbol").asString()).isEqualTo("p");

    JsonNode oldVersion = read(conductor, "/api/v1/score-versions/" + v1.versionId());
    assertThat(oldVersion.get("versionStatus").asString()).isEqualTo("SUPERSEDED");
    assertThat(measuresOf(conductor, v1.versionId())).isEqualTo(measuresBefore);
    assertThat(elementsBefore).hasSize(3);
    assertThat(elementsOf(conductor, v1.versionId())).isEqualTo(elementsBefore);
    assertThat(versionsOf(conductor, v1.scoreId())).hasSize(2);
    assertThat(accompanimentJobCount(v2)).isEqualTo(1);
  }

  /** AT-02: a first draft is published by one save, and an empty save keeps the version. */
  @Test
  void firstVersionIsPublishedAndEmptySaveKeepsVersion() throws Exception {
    Seeded d1 = recognizedDraft("S1");
    JsonNode published =
        saved(
            leader,
            d1.versionId(),
            Map.of(
                "baseVersionStatus",
                "DRAFT",
                "musicElements",
                Map.of(
                    "update",
                    List.of(Map.of("elementId", d1.e2(), "valuePayload", Map.of("pitch", "D4"))))));
    assertThat(versionId(published)).isEqualTo(d1.versionId());
    assertThat(published.get("versionStatus").asString()).isEqualTo("ACTIVE");
    assertThat(published.get("uncertainElementCount").asInt()).isZero();

    JsonNode unchanged =
        saved(leader, d1.versionId(), Map.of("baseVersionStatus", "ACTIVE", "changeSummary", "x"));
    assertThat(versionId(unchanged)).isEqualTo(d1.versionId());
    assertThat(unchanged.get("changeSummary").isNull()).isTrue();
    JsonNode stored = read(leader, "/api/v1/score-versions/" + d1.versionId());
    assertThat(stored.get("changeSummary").isNull()).isTrue();
    assertThat(versionsOf(leader, d1.scoreId())).hasSize(1);
    assertThat(accompanimentJobCount(d1.versionId())).isEqualTo(1);

    Seeded d2 = recognizedDraft("S2");
    JsonNode byConductor = saved(conductor, d2.versionId(), Map.of("baseVersionStatus", "DRAFT"));
    assertThat(versionId(byConductor)).isEqualTo(d2.versionId());
    assertThat(byConductor.get("versionStatus").asString()).isEqualTo("ACTIVE");
    assertThat(byConductor.get("publishedBy").asString()).isEqualTo(conductor.userId().toString());
  }

  /** AT-03: one invalid edit rejects the whole request and changes nothing. */
  @Test
  void invalidEditSavesNothing() throws Exception {
    final Seeded v1 = activeVersion("S");
    final Seeded other = recognizedDraft("other");
    final JsonNode privateNote = createPrivateMemo(member, v1.versionId(), v1.m1(), "p");
    final JsonNode before = stateOf(v1);

    final Map<String, Object> excludeM2 = measureEdit(v1.m2(), true);
    JsonNode foreignMeasure =
        save(
            conductor,
            v1.versionId(),
            400,
            Map.of(
                "baseVersionStatus",
                "ACTIVE",
                "measures",
                List.of(excludeM2, measureEdit(other.m1(), true))));
    assertThat(foreignMeasure.get("code").asString()).isEqualTo("INVALID_REFERENCE");
    assertThat(stateOf(v1)).isEqualTo(before);

    JsonNode updatedAndDeleted =
        save(
            conductor,
            v1.versionId(),
            400,
            elementEdits(
                excludeM2,
                Map.of(
                    "update",
                    List.of(Map.of("elementId", v1.s1(), "beatOffset", 1.0)),
                    "delete",
                    List.of(v1.s1()))));
    assertThat(updatedAndDeleted.get("code").asString()).isEqualTo("INVALID_REFERENCE");
    assertThat(stateOf(v1)).isEqualTo(before);

    JsonNode deletedNote =
        save(
            conductor,
            v1.versionId(),
            409,
            elementEdits(excludeM2, Map.of("delete", List.of(v1.e1()))));
    assertThat(deletedNote.get("code").asString()).isEqualTo("NOT_SYMBOL");
    assertThat(stateOf(v1)).isEqualTo(before);

    JsonNode deletedPrivate =
        save(
            conductor,
            v1.versionId(),
            400,
            Map.of(
                "baseVersionStatus",
                "ACTIVE",
                "measures",
                List.of(excludeM2),
                "annotations",
                Map.of("delete", List.of(privateNote.get("annotationId").asString()))));
    assertThat(deletedPrivate.get("code").asString()).isEqualTo("INVALID_REFERENCE");
    assertThat(stateOf(v1)).isEqualTo(before);

    JsonNode emptyCorrection =
        save(
            conductor,
            v1.versionId(),
            400,
            elementEdits(excludeM2, Map.of("update", List.of(Map.of("elementId", v1.e1())))));
    assertThat(emptyCorrection.get("errors").get(0).get("field").asString())
        .isEqualTo("musicElements.update[0].valuePayload");
    assertThat(stateOf(v1)).isEqualTo(before);
  }

  /** AT-04: a save based on a replaced version and a resent save are both rejected. */
  @Test
  void laterSaveAndResendAreRejected() throws Exception {
    Seeded v1 = activeVersion("S");
    Map<String, Object> firstSave = addSymbol("ACTIVE", v1.m1(), "p");
    UUID v2 = versionId(saved(conductor, v1.versionId(), firstSave));

    JsonNode later =
        save(
            leader,
            v1.versionId(),
            409,
            Map.of("baseVersionStatus", "ACTIVE", "measures", List.of(measureEdit(v1.m2(), true))));
    assertStale(later, conductor, v2);
    assertStale(save(conductor, v1.versionId(), 409, firstSave), conductor, v2);
    assertThat(versionsOf(conductor, v1.scoreId())).hasSize(2);
    assertThat(activeVersionId(member, v1.scoreId())).isEqualTo(v2);

    Seeded d1 = recognizedDraft("S2");
    Map<String, Object> draftSave = addSymbol("DRAFT", d1.m1(), "p");
    assertThat(versionId(saved(leader, d1.versionId(), draftSave))).isEqualTo(d1.versionId());
    assertStale(save(leader, d1.versionId(), 409, draftSave), leader, d1.versionId());
    assertThat(userAdded(elementsOf(leader, d1.versionId()))).hasSize(1);
  }

  /** AT-05: only managers save, and only on the current version once recognition has finished. */
  @Test
  void onlyManagersSaveReadyCurrentVersions() throws Exception {
    final Seeded v0 = activeVersion("S");
    // Saving m-3's current state counts as an edit, so V1 is a copy of V0.
    final UUID v1 =
        versionId(
            saved(
                conductor,
                v0.versionId(),
                Map.of(
                    "baseVersionStatus",
                    "ACTIVE",
                    "measures",
                    List.of(measureEdit(v0.m3(), true)))));
    final UUID v1FirstMeasure =
        UUID.fromString(byStableKey(measuresOf(leader, v1), "m-1").get("measureId").asString());

    UUID recognizingScore = scores.createScore(leader, partGroupId, "S3");
    UUID recognizingPart = scores.createScorePart(leader, recognizingScore, "1st");
    final UUID d3 = versions.createFirstDraft(leader, recognizingScore);
    final Result d3Rows = recognition.seedMeasuresAndElements(d3, standardSpec(recognizingPart));
    ProcessingJob job = jobService.submit(JobType.RECOGNITION, d3, null);
    jobService.markRunning(job.getId(), NOW);

    save(member, v1, 403, addSymbol("ACTIVE", v1FirstMeasure, "p"));
    save(outsider, v1, 404, addSymbol("ACTIVE", v1FirstMeasure, "p"));
    JsonNode recognizing =
        save(leader, d3, 409, addSymbol("DRAFT", d3Rows.measures().get(0).getId(), "p"));
    assertThat(recognizing.get("code").asString()).isEqualTo("VERSION_NOT_READY");
    JsonNode superseded = save(conductor, v0.versionId(), 409, addSymbol("ACTIVE", v0.m1(), "p"));
    assertStale(superseded, conductor, v1);
    save(conductor, v0.versionId(), 400, addSymbol("SUPERSEDED", v0.m1(), "p"));

    assertThat(activeVersionId(member, v0.scoreId())).isEqualTo(v1);
    assertThat(versionsOf(leader, v0.scoreId())).hasSize(2);
    assertThat(versionsOf(leader, recognizingScore)).hasSize(1);
    assertThat(elementsOf(leader, v0.versionId())).hasSize(3);
    assertThat(elementsOf(leader, v1)).hasSize(3);
    assertThat(elementsOf(leader, d3)).hasSize(3);
  }

  /** AT-10: undeleted shared annotations and private annotations survive a save. */
  @Test
  void annotationsSurviveSave() throws Exception {
    Seeded v1 = activeVersion("S");
    UUID v2 =
        versionId(
            saved(
                conductor,
                v1.versionId(),
                annotationEdits(Map.of("create", List.of(memo(v1.m1(), "a"))))));
    final JsonNode originalA = byText(annotationsOf(conductor, v2), "a");
    UUID v3 =
        versionId(
            saved(
                leader,
                v2,
                annotationEdits(
                    Map.of("create", List.of(memo(measureId(leader, v2, "m-2"), "b"))))));
    createPrivateMemo(member, v3, measureId(member, v3, "m-1"), "p");
    final JsonNode v3Before = annotationsOf(conductor, v3);
    assertThat(v3Before).hasSize(2);

    UUID v4 =
        versionId(
            saved(
                conductor,
                v3,
                annotationEdits(
                    Map.of(
                        "create",
                        List.of(memo(measureId(conductor, v3, "m-3"), "c")),
                        "delete",
                        List.of(byText(v3Before, "b").get("annotationId").asString())))));

    final JsonNode forConductor = annotationsOf(conductor, v4);
    assertThat(forConductor).hasSize(2);
    JsonNode a = byText(forConductor, "a");
    assertSharedBy(a, conductor);
    assertThat(a.get("measureId").asString()).isEqualTo(measureId(member, v4, "m-1").toString());
    assertThat(a.get("detached").asBoolean()).isFalse();
    assertThat(a.get("annotationType")).isEqualTo(originalA.get("annotationType"));
    assertThat(a.get("contentPayload")).isEqualTo(originalA.get("contentPayload"));
    assertThat(a.get("sourcePosition")).isEqualTo(originalA.get("sourcePosition"));
    JsonNode c = byText(forConductor, "c");
    assertSharedBy(c, conductor);
    assertThat(c.get("measureId").asString()).isEqualTo(measureId(member, v4, "m-3").toString());

    JsonNode forMember = annotationsOf(member, v4);
    assertThat(forMember).hasSize(3);
    assertThat(byText(forMember, "a")).isEqualTo(a);
    assertThat(byText(forMember, "c")).isEqualTo(c);
    JsonNode p = byText(forMember, "p");
    assertThat(p.get("visibility").asString()).isEqualTo("PRIVATE");
    assertThat(p.get("measureId").asString()).isEqualTo(measureId(member, v4, "m-1").toString());
    assertThat(p.get("detached").asBoolean()).isFalse();

    assertThat(annotationsOf(conductor, v3)).isEqualTo(v3Before);
  }

  /**
   * Correcting an element changes only the fields sent: a user-added symbol keeps {@code
   * USER_ADDED}, any other element becomes {@code CORRECTED} and leaves the uncertain count.
   */
  @Test
  void correctionChangesSentFieldsAndUncertainCount() throws Exception {
    Seeded d1 = recognizedDraft("S");
    JsonNode draft = read(leader, "/api/v1/score-versions/" + d1.versionId());
    assertThat(draft.get("readiness").asString()).isEqualTo("NEEDS_REVIEW");
    assertThat(draft.get("uncertainElementCount").asInt()).isEqualTo(1);

    JsonNode first = saved(leader, d1.versionId(), addSymbol("DRAFT", d1.m1(), "p"));
    assertThat(first.get("readiness").asString()).isEqualTo("NEEDS_REVIEW");
    assertThat(first.get("uncertainElementCount").asInt()).isEqualTo(1);

    JsonNode addedSymbol = userAdded(elementsOf(leader, d1.versionId())).get(0);
    JsonNode second =
        saved(
            leader,
            d1.versionId(),
            Map.of(
                "baseVersionStatus",
                "ACTIVE",
                "musicElements",
                Map.of(
                    "update",
                    List.of(
                        Map.of(
                            "elementId",
                            addedSymbol.get("elementId").asString(),
                            "valuePayload",
                            Map.of("symbol", "mf"),
                            "beatOffset",
                            2.0,
                            "duration",
                            0.5),
                        Map.of("elementId", d1.e2(), "beatOffset", 0.25)))));
    assertThat(second.get("readiness").asString()).isEqualTo("READY");
    assertThat(second.get("uncertainElementCount").asInt()).isZero();

    JsonNode corrected = elementsOf(leader, versionId(second));
    JsonNode symbol = byStableKey(corrected, addedSymbol.get("stableKey").asString());
    assertThat(symbol.get("recognitionStatus").asString()).isEqualTo("USER_ADDED");
    assertThat(symbol.get("valuePayload").get("symbol").asString()).isEqualTo("mf");
    assertThat(symbol.get("beatOffset").asDouble()).isEqualTo(2.0);
    assertThat(symbol.get("duration").asDouble()).isEqualTo(0.5);
    assertThat(symbol.get("sourcePosition")).isEqualTo(addedSymbol.get("sourcePosition"));
    JsonNode e2 = byStableKey(corrected, "e2");
    assertThat(e2.get("recognitionStatus").asString()).isEqualTo("CORRECTED");
    assertThat(e2.get("beatOffset").asDouble()).isEqualTo(0.25);
    assertThat(e2.get("duration").asDouble()).isEqualTo(1.0);
    assertThat(e2.get("valuePayload").get("pitch").asString()).isEqualTo("D4");
  }

  /**
   * Malformed bodies, including {@code null} list items, are {@code 400} before any other check: an
   * outsider does not get {@code 404}.
   */
  @Test
  void malformedRequestIsRejected() throws Exception {
    Seeded v1 = activeVersion("S");
    final JsonNode before = stateOf(v1);
    String id = v1.m1().toString();
    List<String> bodies =
        List.of(
            "{}",
            "{\"baseVersionStatus\":null}",
            "{\"baseVersionStatus\":\"DISCARDED\"}",
            active("\"measures\":[null]"),
            active("\"measures\":[{\"measureId\":\"" + id + "\"}]"),
            active("\"measures\":[{\"isExcluded\":true}]"),
            active("\"musicElements\":{\"create\":[null]}"),
            active(
                "\"musicElements\":{\"create\":[{\"measureId\":\""
                    + id
                    + "\",\"beatOffset\":0,\"duration\":0,\"valuePayload\":{}}]}"),
            active("\"musicElements\":{\"update\":[null]}"),
            active("\"musicElements\":{\"update\":[{\"beatOffset\":1}]}"),
            active("\"musicElements\":{\"delete\":[null]}"),
            active("\"annotations\":{\"create\":[null]}"),
            active(
                "\"annotations\":{\"create\":[{\"sourcePosition\":{},"
                    + "\"annotationType\":\"MEMO\"}]}"),
            active("\"annotations\":{\"delete\":[null]}"));
    for (String body : bodies) {
      MockHttpServletResponse response = perform(outsider, savePath(v1.versionId()), body);
      assertThat(response.getStatus()).as(body).isEqualTo(400);
      assertThat(json(response).get("errors")).as(body).isNotEmpty();
    }
    assertThat(stateOf(v1)).isEqualTo(before);
  }

  private Seeded recognizedDraft(String title) {
    UUID scoreId = scores.createScore(leader, partGroupId, title);
    UUID scorePartId = scores.createScorePart(leader, scoreId, "1st");
    UUID versionId = versions.createFirstDraft(leader, scoreId);
    return new Seeded(
        scoreId, versionId, recognition.complete(versionId, standardSpec(scorePartId)));
  }

  private Seeded activeVersion(String title) {
    Seeded draft = recognizedDraft(title);
    versions.publish(leader, draft.versionId());
    return draft;
  }

  private static Spec standardSpec(UUID scorePartId) {
    return Spec.of(
        MeasureSpec.of(
            scorePartId,
            "m-1",
            "1",
            1,
            ElementSpec.note("e1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED),
            ElementSpec.symbol("s1", 0.0, Map.of("symbol", "f"), RecognitionStatus.RECOGNIZED)),
        MeasureSpec.of(
            scorePartId,
            "m-2",
            "2",
            2,
            ElementSpec.note("e2", 0.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.UNCERTAIN)),
        MeasureSpec.excluded(scorePartId, "m-3", "3", 3));
  }

  private static Map<String, Object> measureEdit(UUID measureId, boolean excluded) {
    return Map.of("measureId", measureId, "isExcluded", excluded);
  }

  private static Map<String, Object> symbol(UUID measureId, String symbol) {
    return Map.of(
        "measureId",
        measureId,
        "beatOffset",
        0,
        "duration",
        0,
        "valuePayload",
        Map.of("symbol", symbol),
        "sourcePosition",
        POSITION);
  }

  private static Map<String, Object> memo(UUID measureId, String text) {
    return Map.of(
        "measureId",
        measureId,
        "sourcePosition",
        POSITION,
        "annotationType",
        "MEMO",
        "contentPayload",
        Map.of("text", text));
  }

  private static Map<String, Object> addSymbol(String baseStatus, UUID measureId, String symbol) {
    return Map.of(
        "baseVersionStatus",
        baseStatus,
        "musicElements",
        Map.of("create", List.of(symbol(measureId, symbol))));
  }

  private static Map<String, Object> elementEdits(
      Map<String, Object> measureEdit, Map<String, Object> musicElements) {
    return Map.of(
        "baseVersionStatus",
        "ACTIVE",
        "measures",
        List.of(measureEdit),
        "musicElements",
        musicElements);
  }

  private static Map<String, Object> annotationEdits(Map<String, Object> annotations) {
    return Map.of("baseVersionStatus", "ACTIVE", "annotations", annotations);
  }

  private static String active(String edits) {
    return "{\"baseVersionStatus\":\"ACTIVE\"," + edits + "}";
  }

  private void assertStale(JsonNode problem, Account publisher, UUID activeVersionId) {
    assertThat(problem.get("code").asString()).isEqualTo("STALE_BASE_VERSION");
    assertThat(problem.get("publishedBy").asString()).isEqualTo(publisher.userId().toString());
    assertThat(problem.get("publishedAt").asString())
        .isEqualTo(
            scoreVersions.findById(activeVersionId).orElseThrow().getStatusChangedAt().toString());
  }

  private static void assertSharedBy(JsonNode annotation, Account author) {
    assertThat(annotation.get("visibility").asString()).isEqualTo("SHARED");
    assertThat(annotation.get("authorId").asString()).isEqualTo(author.userId().toString());
  }

  /** Everything a rejected save must leave as it was, annotations as seen by the member. */
  private JsonNode stateOf(Seeded seeded) throws Exception {
    UUID versionId = seeded.versionId();
    return objectMapper.valueToTree(
        Map.of(
            "active",
            activeVersionId(member, seeded.scoreId()).toString(),
            "versions",
            versionsOf(conductor, seeded.scoreId()),
            "measures",
            measuresOf(member, versionId),
            "elements",
            elementsOf(member, versionId),
            "annotations",
            annotationsOf(member, versionId),
            "accompanimentJobs",
            accompanimentJobCount(versionId)));
  }

  private long accompanimentJobCount(UUID versionId) {
    return jobService.list(versionId, PageRequest.of(0, 20)).stream()
        .filter(job -> job.getJobType() == JobType.ACCOMPANIMENT)
        .count();
  }

  private JsonNode createPrivateMemo(Account author, UUID versionId, UUID measureId, String text)
      throws Exception {
    Map<String, Object> body =
        Map.of(
            "measureId",
            measureId,
            "sourcePosition",
            POSITION,
            "annotationType",
            "MEMO",
            "contentPayload",
            Map.of("text", text),
            "visibility",
            "PRIVATE");
    MockHttpServletResponse response =
        perform(
            author,
            "/api/v1/score-versions/" + versionId + "/annotations",
            objectMapper.writeValueAsString(body));
    assertThat(response.getStatus()).isEqualTo(201);
    return json(response);
  }

  private JsonNode saved(Account caller, UUID versionId, Map<String, Object> body)
      throws Exception {
    return save(caller, versionId, 200, body);
  }

  private JsonNode save(
      Account caller, UUID versionId, int expectedStatus, Map<String, Object> body)
      throws Exception {
    MockHttpServletResponse response =
        perform(caller, savePath(versionId), objectMapper.writeValueAsString(body));
    assertThat(response.getStatus())
        .as(response.getContentAsString(StandardCharsets.UTF_8))
        .isEqualTo(expectedStatus);
    return json(response);
  }

  private static String savePath(UUID versionId) {
    return "/api/v1/score-versions/" + versionId + "/save-edits";
  }

  private MockHttpServletResponse perform(Account caller, String path, String body)
      throws Exception {
    MockHttpServletRequestBuilder request =
        post(path)
            .with(bearer(caller.accessToken()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(body);
    return mvc.perform(request).andReturn().getResponse();
  }

  private JsonNode read(Account caller, String path) throws Exception {
    MockHttpServletResponse response =
        mvc.perform(get(path).with(bearer(caller.accessToken()))).andReturn().getResponse();
    assertThat(response.getStatus()).as(path).isEqualTo(200);
    return json(response);
  }

  private JsonNode json(MockHttpServletResponse response) throws Exception {
    return objectMapper.readTree(response.getContentAsString(StandardCharsets.UTF_8));
  }

  private JsonNode measuresOf(Account caller, UUID versionId) throws Exception {
    return read(caller, "/api/v1/score-versions/" + versionId + "/measures");
  }

  private JsonNode elementsOf(Account caller, UUID versionId) throws Exception {
    return read(caller, "/api/v1/score-versions/" + versionId + "/music-elements");
  }

  private JsonNode annotationsOf(Account caller, UUID versionId) throws Exception {
    return read(caller, "/api/v1/score-versions/" + versionId + "/annotations");
  }

  private JsonNode versionsOf(Account caller, UUID scoreId) throws Exception {
    return read(caller, "/api/v1/scores/" + scoreId + "/score-versions").get("content");
  }

  private UUID activeVersionId(Account caller, UUID scoreId) throws Exception {
    return versionId(read(caller, "/api/v1/scores/" + scoreId + "/active-version"));
  }

  private UUID measureId(Account caller, UUID versionId, String stableKey) throws Exception {
    return UUID.fromString(
        byStableKey(measuresOf(caller, versionId), stableKey).get("measureId").asString());
  }

  private static UUID versionId(JsonNode version) {
    return UUID.fromString(version.get("versionId").asString());
  }

  private static JsonNode byStableKey(JsonNode rows, String stableKey) {
    for (JsonNode row : rows) {
      if (stableKey.equals(row.get("stableKey").asString())) {
        return row;
      }
    }
    throw new AssertionError("No row with stableKey " + stableKey + " in " + rows);
  }

  private static JsonNode byText(JsonNode annotations, String text) {
    for (JsonNode annotation : annotations) {
      if (text.equals(annotation.get("contentPayload").get("text").asString())) {
        return annotation;
      }
    }
    throw new AssertionError("No annotation with text " + text + " in " + annotations);
  }

  private static List<JsonNode> userAdded(JsonNode elements) {
    List<JsonNode> added = new ArrayList<>();
    for (JsonNode element : elements) {
      if ("USER_ADDED".equals(element.get("recognitionStatus").asString())) {
        added.add(element);
      }
    }
    return added;
  }

  /** A score version with the standard measures and elements. */
  private record Seeded(UUID scoreId, UUID versionId, Result rows) {

    UUID m1() {
      return rows.measures().get(0).getId();
    }

    UUID m2() {
      return rows.measures().get(1).getId();
    }

    UUID m3() {
      return rows.measures().get(2).getId();
    }

    UUID e1() {
      return rows.elements().get(0).getId();
    }

    UUID s1() {
      return rows.elements().get(1).getId();
    }

    UUID e2() {
      return rows.elements().get(2).getId();
    }
  }
}
