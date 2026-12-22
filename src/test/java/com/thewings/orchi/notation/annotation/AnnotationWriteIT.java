package com.thewings.orchi.notation.annotation;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.json.JsonPayloads;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.notation.MeasureRepository;
import com.thewings.orchi.notation.MusicElementRepository;
import com.thewings.orchi.notation.RecognitionStatus;
import com.thewings.orchi.score.ScoreVersionTestHelper;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-46 &amp; AT-48: annotation creation visibility/version rules and same-version measure checks.
 */
class AnnotationWriteIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired AnnotationRepository annotations;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired JobService jobService;
  @Autowired JsonPayloads jsonPayloads;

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
   * AT-46: SHARED requires AUTHOR(v) on a DRAFT (409 NOT_DRAFT on ACTIVE, 403 for another manager);
   * PRIVATE requires VERSION_VIEWER(v) on an ACTIVE version (404 for MEMBER on DRAFT, 409
   * NOT_ACTIVE for manager on DRAFT).
   */
  @Test
  void visibilityAndVersionStatusRules() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, part, member.userId());

    UUID scoreId = scores.createScore(leader, part, "S1");
    UUID va = versions.createAndPublishFirst(leader, scoreId);
    UUID vd = versions.deriveDraft(leader, scoreId, va);

    String sharedBody = memoBody("SHARED", null);
    String privateBody = memoBody("PRIVATE", null);

    // 1. L posts SHARED on ACTIVE version VA -> 409 NOT_DRAFT; VA remains empty.
    mvc.perform(
            post("/api/v1/score-versions/" + va + "/annotations")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(sharedBody))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_DRAFT"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/not-draft"));
    assertThat(annotations.findByVersionIdOrderByIdAsc(va)).isEmpty();

    // 2. M posts PRIVATE on DRAFT version VD -> 404 (draft not visible to member); VD empty.
    mvc.perform(
            post("/api/v1/score-versions/" + vd + "/annotations")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(privateBody))
        .andExpect(status().isNotFound());
    assertThat(annotations.findByVersionIdOrderByIdAsc(vd)).isEmpty();

    // 3. C (other manager, not author of VD) posts SHARED on VD -> 403; VD empty.
    mvc.perform(
            post("/api/v1/score-versions/" + vd + "/annotations")
                .with(bearer(conductor.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(sharedBody))
        .andExpect(status().isForbidden());
    assertThat(annotations.findByVersionIdOrderByIdAsc(vd)).isEmpty();

    // 4. L (author of VD) posts SHARED on VD -> 201, authorId = L, detached = false.
    String createdSharedBody =
        mvc.perform(
                post("/api/v1/score-versions/" + vd + "/annotations")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(sharedBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.versionId").value(vd.toString()))
            .andExpect(jsonPath("$.authorId").value(leader.userId().toString()))
            .andExpect(jsonPath("$.measureId").value(nullValue()))
            .andExpect(jsonPath("$.annotationType").value("MEMO"))
            .andExpect(jsonPath("$.visibility").value("SHARED"))
            .andExpect(jsonPath("$.detached").value(false))
            .andExpect(jsonPath("$.sourcePosition.page").value(0))
            .andExpect(jsonPath("$.sourcePosition.x").value(1))
            .andExpect(jsonPath("$.sourcePosition.y").value(2))
            .andExpect(jsonPath("$.contentPayload.text").value("크게"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    String sharedId = objectMapper.readTree(createdSharedBody).get("annotationId").asString();
    mvc.perform(get("/api/v1/annotations/" + sharedId).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.annotationId").value(sharedId));

    // 5. M posts PRIVATE on ACTIVE version VA -> 201, Location header, authorId = M, detached =
    // false.
    var privateResult =
        mvc.perform(
                post("/api/v1/score-versions/" + va + "/annotations")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(privateBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.versionId").value(va.toString()))
            .andExpect(jsonPath("$.authorId").value(member.userId().toString()))
            .andExpect(jsonPath("$.visibility").value("PRIVATE"))
            .andExpect(jsonPath("$.detached").value(false))
            .andExpect(jsonPath("$.contentPayload.text").value("크게"))
            .andReturn();
    String privateId =
        objectMapper
            .readTree(privateResult.getResponse().getContentAsString(StandardCharsets.UTF_8))
            .get("annotationId")
            .asString();
    assertThat(privateResult.getResponse().getHeader("Location"))
        .isEqualTo("/api/v1/annotations/" + privateId);

    // 6. L posts PRIVATE on DRAFT version VD -> 409 NOT_ACTIVE; VD annotations unchanged (still 1).
    mvc.perform(
            post("/api/v1/score-versions/" + vd + "/annotations")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(privateBody))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_ACTIVE"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/not-active"));
    assertThat(annotations.findByVersionIdOrderByIdAsc(vd))
        .extracting(a -> a.getId().toString())
        .containsExactly(sharedId);
  }

  /**
   * AT-48: measureId on POST and PATCH must belong to the annotation's own version; otherwise 400
   * INVALID_REFERENCE and existing annotation state stays unchanged.
   */
  @Test
  void measureMustBelongToSameVersion() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, part, member.userId());

    UUID scoreA = scores.createScore(leader, part, "SA");
    UUID spA = scores.createScorePart(leader, scoreA, "1st");
    UUID va = versions.createFirstDraft(leader, scoreA);
    Result vaResult =
        recognition.complete(
            va,
            Spec.of(
                MeasureSpec.of(
                    spA,
                    "m-a-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-a-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    final UUID ma = vaResult.measures().get(0).getId();
    versions.publish(leader, va);

    UUID scoreB = scores.createScore(leader, part, "SB");
    UUID spB = scores.createScorePart(leader, scoreB, "1st");
    UUID vb = versions.createFirstDraft(leader, scoreB);
    Result vbResult =
        recognition.complete(
            vb,
            Spec.of(
                MeasureSpec.of(
                    spB,
                    "m-b-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-b-1", 0.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.RECOGNIZED))));
    UUID mb = vbResult.measures().get(0).getId();
    versions.publish(leader, vb);

    // 1. M creates PRIVATE annotation on VA referencing MB (from VB) -> 400 INVALID_REFERENCE.
    mvc.perform(
            post("/api/v1/score-versions/" + va + "/annotations")
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memoBody("PRIVATE", mb)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REFERENCE"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/invalid-reference"));
    assertThat(annotations.findByVersionIdOrderByIdAsc(va)).isEmpty();

    // 2. M creates PRIVATE annotation on VA referencing MA -> 201.
    String createdBody =
        mvc.perform(
                post("/api/v1/score-versions/" + va + "/annotations")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(memoBody("PRIVATE", ma)))
            .andExpect(status().isCreated())
            .andExpect(header().exists("Location"))
            .andExpect(jsonPath("$.measureId").value(ma.toString()))
            .andExpect(jsonPath("$.versionId").value(va.toString()))
            .andExpect(jsonPath("$.detached").value(false))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode createdJson = objectMapper.readTree(createdBody);
    String annotationId = createdJson.get("annotationId").asString();

    // 3. M patches the annotation with measureId = MB -> 400 INVALID_REFERENCE; full state
    // unchanged.
    mvc.perform(
            patch("/api/v1/annotations/" + annotationId)
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"measureId\":\"" + mb + "\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REFERENCE"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/invalid-reference"));

    String afterPatchBody =
        mvc.perform(get("/api/v1/annotations/" + annotationId).with(bearer(member.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(objectMapper.readTree(afterPatchBody)).isEqualTo(createdJson);

    // Explicit measureId: null unlinks the measure while keeping other fields intact.
    mvc.perform(
            patch("/api/v1/annotations/" + annotationId)
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"measureId\":null}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.measureId").value(nullValue()))
        .andExpect(jsonPath("$.contentPayload.text").value("크게"));

    // Omitting measureId leaves it unchanged when updating sourcePosition.
    mvc.perform(
            patch("/api/v1/annotations/" + annotationId)
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"measureId\":\"" + ma + "\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.measureId").value(ma.toString()));
    mvc.perform(
            patch("/api/v1/annotations/" + annotationId)
                .with(bearer(member.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sourcePosition\":{\"page\":1,\"x\":9,\"y\":9}}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.measureId").value(ma.toString()))
        .andExpect(jsonPath("$.sourcePosition.page").value(1));
  }

  private String memoBody(String visibility, UUID measureId) {
    Map<String, Object> body = new LinkedHashMap<>();
    if (measureId != null) {
      body.put("measureId", measureId.toString());
    }
    body.put("annotationType", "MEMO");
    body.put("sourcePosition", Map.of("page", 0, "x", 1, "y", 2));
    body.put("contentPayload", Map.of("text", "크게"));
    body.put("visibility", visibility);
    return objectMapper.writeValueAsString(body);
  }
}
