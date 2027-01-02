package com.thewings.orci.notation.annotation;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.notation.Annotation;
import com.thewings.orci.notation.AnnotationVisibility;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.notation.RecognitionStatus;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.score.version.ScoreVersionService;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
 * AT-49 &amp; AT-50: publish carry-over of PRIVATE annotations by measure stableKey and
 * serialization of PRIVATE annotation writes with saving a new version.
 *
 * <p>A saved version always has every measure of its base, so the tests that need an unmatched
 * measure derive a draft through {@link ScoreVersionService} and remove the measure before
 * publishing it.
 */
class AnnotationCarryOverIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired AnnotationRepository annotations;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired JobService jobService;
  @Autowired JsonPayloads jsonPayloads;
  @Autowired ScoreVersionService versionService;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;
  RecognitionFixtures recognition;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    recognition = new RecognitionFixtures(measures, elements, jobService, jsonPayloads);
  }

  /**
   * AT-49: publishing V2 carries over all PRIVATE annotations from V1 with new IDs, matches
   * measures by stableKey, marks unmatched linked ones detached=true with measureId=null, leaves
   * unlinked ones detached=false, ignores V1's SHARED annotation, preserves all V1 annotations, and
   * enforces detached=false-only on PATCH.
   */
  @Test
  void publishCarriesPrivateAnnotations() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, part, member.userId());

    UUID scoreId = scores.createScore(leader, part, "S1");
    UUID sp1 = scores.createScorePart(leader, scoreId, "1st");

    // Create V1 with measures m1 and m2, plus 1 SHARED annotation saved on publish.
    UUID v1 = versions.createFirstDraft(leader, scoreId);
    Result v1Seeded =
        recognition.complete(
            v1,
            Spec.of(
                MeasureSpec.of(
                    sp1,
                    "m1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    sp1,
                    "m2",
                    "2",
                    2,
                    ElementSpec.note(
                        "e2", 0.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.RECOGNIZED))));
    UUID v1M1 = v1Seeded.measures().get(0).getId();
    UUID v1M2 = v1Seeded.measures().get(1).getId();

    versions.saveEdits(
        leader,
        v1,
        Map.of(
            "baseVersionStatus",
            "DRAFT",
            "annotations",
            Map.of(
                "create",
                List.of(
                    Map.of(
                        "measureId",
                        v1M1,
                        "sourcePosition",
                        Map.of("page", 0, "x", 5, "y", 5),
                        "annotationType",
                        "MEMO",
                        "contentPayload",
                        Map.of("text", "공유"))))));
    final UUID v1SharedId = annotations.findByVersionIdOrderByIdAsc(v1).get(0).getId();

    // M creates 3 PRIVATE annotations on ACTIVE V1: on m1, on m2, and without a measure.
    Map<String, Object> pos1 = Map.of("page", 0, "x", 10, "y", 11);
    Map<String, Object> payload1 = Map.of("text", "m1 메모");
    JsonNode v1PrivM1 = createAnnotation(member, v1, "PRIVATE", v1M1, pos1, payload1);

    Map<String, Object> pos2 = Map.of("page", 0, "x", 20, "y", 21);
    Map<String, Object> payload2 = Map.of("text", "m2 메모");
    JsonNode v1PrivM2 = createAnnotation(member, v1, "PRIVATE", v1M2, pos2, payload2);

    Map<String, Object> pos3 = Map.of("page", 0, "x", 30, "y", 31);
    Map<String, Object> payload3 = Map.of("text", "자유 메모");
    JsonNode v1PrivFree = createAnnotation(member, v1, "PRIVATE", null, pos3, payload3);

    final Set<String> v1AnnotationIds =
        Set.of(
            v1SharedId.toString(),
            v1PrivM1.get("annotationId").asString(),
            v1PrivM2.get("annotationId").asString(),
            v1PrivFree.get("annotationId").asString());
    List<AnnotationSnapshot> v1BeforePublish = snapshotDbAnnotations(v1);
    assertThat(v1BeforePublish).hasSize(4);

    // Derive draft V2 from V1 and remove V2's m2 measure row (and its elements) via fixture.
    UUID v2 = versionService.deriveScoreVersion(leader.userId(), v1, null);
    List<Measure> v2Measures = measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(v2);
    final Measure v2M1 =
        v2Measures.stream().filter(m -> "m1".equals(m.getStableKey())).findFirst().orElseThrow();
    Measure v2M2 =
        v2Measures.stream().filter(m -> "m2".equals(m.getStableKey())).findFirst().orElseThrow();
    elements.deleteAll(
        elements.findByVersionId(v2).stream()
            .filter(e -> e.getMeasureId().equals(v2M2.getId()))
            .toList());
    elements.flush();
    measures.delete(v2M2);
    measures.flush();

    // Manager publishes V2.
    versions.publish(leader, v2);

    // M lists annotations on V2 -> 3 PRIVATE annotations with brand-new IDs, no SHARED from V1.
    String v2ListBody =
        mvc.perform(
                get("/api/v1/score-versions/" + v2 + "/annotations")
                    .with(bearer(member.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode v2List = objectMapper.readTree(v2ListBody);
    assertThat(v2List).hasSize(3);

    // Publishing itself carries no SHARED annotation: V2 has none at all (even in DB).
    assertThat(annotations.findByVersionIdOrderByIdAsc(v2)).hasSize(3);
    assertThat(
            annotations.findByVersionIdAndVisibilityOrderByIdAsc(v2, AnnotationVisibility.SHARED))
        .isEmpty();

    Map<String, JsonNode> byText = new HashMap<>();
    Set<String> v2Ids = new HashSet<>();
    for (JsonNode item : v2List) {
      String id = item.get("annotationId").asString();
      assertThat(id).isNotIn(v1AnnotationIds);
      v2Ids.add(id);
      assertThat(item.get("versionId").asString()).isEqualTo(v2.toString());
      assertThat(item.get("authorId").asString()).isEqualTo(member.userId().toString());
      assertThat(item.get("visibility").asString()).isEqualTo("PRIVATE");
      byText.put(item.get("contentPayload").get("text").asString(), item);
    }
    assertThat(v2Ids).hasSize(3);

    // m1 annotation: linked to V2's m1, detached = false, position & payload preserved.
    JsonNode carriedM1 = byText.get("m1 메모");
    assertThat(carriedM1).isNotNull();
    assertThat(carriedM1.get("measureId").asString()).isEqualTo(v2M1.getId().toString());
    assertThat(carriedM1.get("measureId").asString()).isNotEqualTo(v1M1.toString());
    assertThat(carriedM1.get("detached").asBoolean()).isFalse();
    assertThat(carriedM1.get("sourcePosition")).isEqualTo(v1PrivM1.get("sourcePosition"));
    assertThat(carriedM1.get("contentPayload")).isEqualTo(v1PrivM1.get("contentPayload"));

    // m2 annotation: measureId = null, detached = true, position & payload preserved.
    JsonNode carriedM2 = byText.get("m2 메모");
    assertThat(carriedM2).isNotNull();
    assertThat(carriedM2.get("measureId").isNull()).isTrue();
    assertThat(carriedM2.get("detached").asBoolean()).isTrue();
    assertThat(carriedM2.get("sourcePosition")).isEqualTo(v1PrivM2.get("sourcePosition"));
    assertThat(carriedM2.get("contentPayload")).isEqualTo(v1PrivM2.get("contentPayload"));

    // Unlinked annotation: measureId = null, detached = false, position & payload preserved.
    JsonNode carriedFree = byText.get("자유 메모");
    assertThat(carriedFree).isNotNull();
    assertThat(carriedFree.get("measureId").isNull()).isTrue();
    assertThat(carriedFree.get("detached").asBoolean()).isFalse();
    assertThat(carriedFree.get("sourcePosition")).isEqualTo(v1PrivFree.get("sourcePosition"));
    assertThat(carriedFree.get("contentPayload")).isEqualTo(v1PrivFree.get("contentPayload"));

    // All 4 original annotations on V1 remain completely unchanged.
    assertThat(snapshotDbAnnotations(v1)).containsExactlyElementsOf(v1BeforePublish);

    // PATCH {"detached": true} on carriedM2 -> 400; annotation stays detached=true unchanged.
    String carriedM2Id = carriedM2.get("annotationId").asString();
    mvc.perform(
            patch("/api/v1/annotations/" + carriedM2Id)
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"detached\":true}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("detached"));

    String afterRejectedPatch =
        mvc.perform(get("/api/v1/annotations/" + carriedM2Id).with(bearer(member.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(objectMapper.readTree(afterRejectedPatch)).isEqualTo(carriedM2);

    // PATCH {"detached": false} on carriedM2 -> 200, detached becomes false.
    mvc.perform(
            patch("/api/v1/annotations/" + carriedM2Id)
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"detached\":false}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.annotationId").value(carriedM2Id))
        .andExpect(jsonPath("$.detached").value(false))
        .andExpect(jsonPath("$.measureId").value(nullValue()));

    mvc.perform(get("/api/v1/annotations/" + carriedM2Id).with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.detached").value(false));
  }

  /**
   * Re-linking a carried-over detached annotation to a measure of the new version via PATCH clears
   * {@code detached} in both the HTTP response and the persisted row.
   */
  @Test
  void relinkingDetachedAnnotationClearsDetached() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, part, member.userId());

    UUID scoreId = scores.createScore(leader, part, "S-relink");
    UUID sp1 = scores.createScorePart(leader, scoreId, "1st");

    UUID v1 = versions.createFirstDraft(leader, scoreId);
    Result v1Seeded =
        recognition.complete(
            v1,
            Spec.of(
                MeasureSpec.of(
                    sp1,
                    "m1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    sp1,
                    "m2",
                    "2",
                    2,
                    ElementSpec.note(
                        "e2", 0.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.RECOGNIZED))));
    UUID v1M2 = v1Seeded.measures().get(1).getId();
    versions.publish(leader, v1);

    createAnnotation(
        member,
        v1,
        "PRIVATE",
        v1M2,
        Map.of("page", 0, "x", 20, "y", 21),
        Map.of("text", "relink target"));

    UUID v2 = versionService.deriveScoreVersion(leader.userId(), v1, null);
    List<Measure> v2Measures = measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(v2);
    final Measure v2M1 =
        v2Measures.stream().filter(m -> "m1".equals(m.getStableKey())).findFirst().orElseThrow();
    Measure v2M2 =
        v2Measures.stream().filter(m -> "m2".equals(m.getStableKey())).findFirst().orElseThrow();
    elements.deleteAll(
        elements.findByVersionId(v2).stream()
            .filter(e -> e.getMeasureId().equals(v2M2.getId()))
            .toList());
    elements.flush();
    measures.delete(v2M2);
    measures.flush();

    versions.publish(leader, v2);

    List<Annotation> carried = annotations.findByVersionIdOrderByIdAsc(v2);
    assertThat(carried).hasSize(1);
    UUID carriedId = carried.get(0).getId();
    assertThat(carried.get(0).getMeasureId()).isNull();
    assertThat(carried.get(0).isDetached()).isTrue();

    // Re-link via PATCH with only measureId (no detached field) -> measureId set & detached=false.
    mvc.perform(
            patch("/api/v1/annotations/" + carriedId)
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"measureId\":\"" + v2M1.getId() + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.annotationId").value(carriedId.toString()))
        .andExpect(jsonPath("$.measureId").value(v2M1.getId().toString()))
        .andExpect(jsonPath("$.detached").value(false));

    Annotation persisted = annotations.findById(carriedId).orElseThrow();
    assertThat(persisted.getMeasureId()).isEqualTo(v2M1.getId());
    assertThat(persisted.isDetached()).isFalse();

    mvc.perform(get("/api/v1/annotations/" + carriedId).with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.measureId").value(v2M1.getId().toString()))
        .andExpect(jsonPath("$.detached").value(false));
  }

  /**
   * AT-50: SUPERSEDED version rejects PRIVATE PATCH/DELETE/POST with 409 NOT_ACTIVE; concurrent
   * PRIVATE POST on W1 and saving W2 from W1 serialize under ScoreLock so W1 never holds an
   * annotation missing from W2.
   */
  @Test
  void supersededVersionRejectsPrivateWrites() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");

    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());

    // Score SA: V1 (SUPERSEDED) and V2 (ACTIVE); PL is L's PRIVATE annotation on V1.
    UUID scoreA = scores.createScore(leader, part, "SA");
    UUID v1 = versions.createAndPublishFirst(leader, scoreA);
    JsonNode pl =
        createAnnotation(
            leader, v1, "PRIVATE", null, Map.of("page", 0, "x", 1, "y", 2), Map.of("text", "L필기"));
    String plId = pl.get("annotationId").asString();
    versions.saveNextVersion(conductor, v1);

    List<AnnotationSnapshot> v1Before = snapshotDbAnnotations(v1);

    // 1. L PATCH PL on SUPERSEDED V1 -> 409 NOT_ACTIVE; PL unchanged.
    mvc.perform(
            patch("/api/v1/annotations/" + plId)
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"contentPayload\":{\"text\":\"수정시도\"}}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_ACTIVE"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/not-active"));
    assertThat(getAnnotation(leader, plId)).isEqualTo(pl);

    // 2. L DELETE PL on SUPERSEDED V1 -> 409 NOT_ACTIVE; PL unchanged.
    mvc.perform(delete("/api/v1/annotations/" + plId).with(bearer(leader.accessToken())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_ACTIVE"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/not-active"));
    assertThat(getAnnotation(leader, plId)).isEqualTo(pl);

    // 3. L POST PRIVATE on SUPERSEDED V1 -> 409 NOT_ACTIVE; V1 annotations unchanged.
    String newPrivateBody =
        annotationJson("PRIVATE", null, Map.of("page", 0, "x", 3, "y", 4), Map.of("text", "신규"));
    mvc.perform(
            post("/api/v1/score-versions/" + v1 + "/annotations")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(newPrivateBody))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_ACTIVE"))
        .andExpect(jsonPath("$.type").value("https://orchi.fun/problems/not-active"));
    assertThat(snapshotDbAnnotations(v1)).containsExactlyElementsOf(v1Before);

    // Score SB: active W1 (measure stableKey m1).
    UUID scoreB = scores.createScore(leader, part, "SB");
    UUID spB = scores.createScorePart(leader, scoreB, "1st");
    UUID w1 = versions.createFirstDraft(leader, scoreB);
    Result w1Seeded =
        recognition.complete(
            w1,
            Spec.of(
                MeasureSpec.of(
                    spB,
                    "m1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e1", 0.0, 1.0, Map.of("pitch", "E4"), RecognitionStatus.RECOGNIZED))));
    UUID w1M1 = w1Seeded.measures().get(0).getId();
    versions.publish(leader, w1);

    final String saveBody =
        objectMapper.writeValueAsString(
            Map.of(
                "baseVersionStatus",
                "ACTIVE",
                "measures",
                List.of(Map.of("measureId", w1M1, "isExcluded", true))));
    String raceBody =
        annotationJson("PRIVATE", w1M1, Map.of("page", 0, "x", 7, "y", 8), Map.of("text", "동시 필기"));

    // 4. Concurrently: L POST PRIVATE on W1 (m1) vs C saving edits on W1 behind a latch.
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    MockHttpServletResponse annotateResponse;
    MockHttpServletResponse saveResponse;
    try {
      Future<MockHttpServletResponse> annotateFuture =
          pool.submit(
              () -> {
                ready.countDown();
                go.await();
                return mvc.perform(
                        post("/api/v1/score-versions/" + w1 + "/annotations")
                            .with(bearer(leader.accessToken()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(raceBody))
                    .andReturn()
                    .getResponse();
              });
      final Future<MockHttpServletResponse> saveFuture =
          pool.submit(
              () -> {
                ready.countDown();
                go.await();
                return mvc.perform(
                        post("/api/v1/score-versions/" + w1 + "/save-edits")
                            .with(bearer(conductor.accessToken()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(saveBody))
                    .andReturn()
                    .getResponse();
              });
      assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
      go.countDown();

      annotateResponse = annotateFuture.get(15, TimeUnit.SECONDS);
      saveResponse = saveFuture.get(15, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }

    assertThat(saveResponse.getStatus()).isEqualTo(200);
    assertThat(annotateResponse.getStatus()).isIn(201, 409);

    UUID w2 =
        UUID.fromString(
            objectMapper
                .readTree(saveResponse.getContentAsString(StandardCharsets.UTF_8))
                .get("versionId")
                .asString());
    final UUID w2M1 =
        measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(w2).get(0).getId();

    List<Annotation> w1Annotations = annotations.findByVersionIdOrderByIdAsc(w1);
    List<Annotation> w2Annotations = annotations.findByVersionIdOrderByIdAsc(w2);

    if (annotateResponse.getStatus() == 201) {
      // Annotation committed before the save: both W1 and W2 have L's annotation (carried over).
      assertThat(w1Annotations).hasSize(1);
      assertThat(w2Annotations).hasSize(1);
      Annotation onW1 = w1Annotations.get(0);
      Annotation onW2 = w2Annotations.get(0);
      assertThat(onW1.getAuthorId()).isEqualTo(leader.userId());
      assertThat(onW1.getMeasureId()).isEqualTo(w1M1);
      assertThat(onW2.getId()).isNotEqualTo(onW1.getId());
      assertThat(onW2.getAuthorId()).isEqualTo(leader.userId());
      assertThat(onW2.getMeasureId()).isEqualTo(w2M1);
      assertThat(onW2.isDetached()).isFalse();
      assertThat(jsonPayloads.read(onW2.getContentPayload()))
          .isEqualTo(jsonPayloads.read(onW1.getContentPayload()));
    } else {
      // Save committed first: annotation rejected with 409 NOT_ACTIVE and absent from W1 & W2.
      JsonNode conflict =
          objectMapper.readTree(annotateResponse.getContentAsString(StandardCharsets.UTF_8));
      assertThat(conflict.get("code").asString()).isEqualTo("NOT_ACTIVE");
      assertThat(w1Annotations).isEmpty();
      assertThat(w2Annotations).isEmpty();
    }
  }

  private JsonNode createAnnotation(
      Account caller,
      UUID versionId,
      String visibility,
      UUID measureId,
      Map<String, Object> sourcePosition,
      Map<String, Object> contentPayload)
      throws Exception {
    String response =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/annotations")
                    .with(bearer(caller.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(annotationJson(visibility, measureId, sourcePosition, contentPayload)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    return objectMapper.readTree(response);
  }

  private JsonNode getAnnotation(Account caller, String annotationId) throws Exception {
    String body =
        mvc.perform(get("/api/v1/annotations/" + annotationId).with(bearer(caller.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    return objectMapper.readTree(body);
  }

  private String annotationJson(
      String visibility,
      UUID measureId,
      Map<String, Object> sourcePosition,
      Map<String, Object> contentPayload) {
    Map<String, Object> body = new LinkedHashMap<>();
    if (measureId != null) {
      body.put("measureId", measureId.toString());
    }
    body.put("annotationType", "MEMO");
    body.put("sourcePosition", sourcePosition);
    body.put("contentPayload", contentPayload);
    body.put("visibility", visibility);
    return objectMapper.writeValueAsString(body);
  }

  private List<AnnotationSnapshot> snapshotDbAnnotations(UUID versionId) {
    return annotations.findByVersionIdOrderByIdAsc(versionId).stream()
        .map(
            a ->
                new AnnotationSnapshot(
                    a.getId(),
                    a.getVersionId(),
                    a.getAuthorId(),
                    a.getMeasureId(),
                    jsonPayloads.read(a.getSourcePosition()),
                    a.getAnnotationType().name(),
                    jsonPayloads.read(a.getContentPayload()),
                    a.getVisibility(),
                    a.isDetached()))
        .toList();
  }

  private record AnnotationSnapshot(
      UUID id,
      UUID versionId,
      UUID authorId,
      UUID measureId,
      Map<String, Object> sourcePosition,
      String annotationType,
      Map<String, Object> contentPayload,
      AnnotationVisibility visibility,
      boolean detached) {}
}
