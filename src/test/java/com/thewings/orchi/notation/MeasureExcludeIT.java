package com.thewings.orchi.notation;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.json.JsonPayloads;
import com.thewings.orchi.jobs.JobService;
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
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/** AT-45: uncertain element count drives readiness and measure exclude/include obey draft rules. */
class MeasureExcludeIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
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
   * AT-45: NEEDS_REVIEW with 2 uncertain elements, exclude/include on draft, 403 for other manager,
   * 409 NOT_DRAFT on active measure, and PATCH on uncertain element reduces count to 1.
   */
  @Test
  void uncertainCountAndExcludeInclude() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());

    // Active version VA with measure MA on score S1.
    UUID scoreActive = scores.createScore(leader, part, "ActiveScore");
    UUID spActive = scores.createScorePart(leader, scoreActive, "1st");
    UUID va = versions.createFirstDraft(leader, scoreActive);
    Result vaSeeded =
        recognition.complete(
            va,
            Spec.of(
                MeasureSpec.of(
                    spActive,
                    "m-0-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-0-1-1",
                        0.0,
                        1.0,
                        Map.of("pitch", "C4"),
                        RecognitionStatus.RECOGNIZED))));
    final UUID maId = vaSeeded.measures().get(0).getId();
    versions.publish(leader, va);

    // Draft version V (author L) with 4 elements, 2 of which are UNCERTAIN, and measure M1.
    UUID scoreDraft = scores.createScore(leader, part, "DraftScore");
    UUID spDraft = scores.createScorePart(leader, scoreDraft, "1st");
    UUID v = versions.createFirstDraft(leader, scoreDraft);
    Result draftSeeded =
        recognition.complete(
            v,
            Spec.of(
                MeasureSpec.of(
                    spDraft,
                    "m-0-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e-0-1-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED),
                    ElementSpec.note(
                        "e-0-1-2", 1.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.UNCERTAIN),
                    ElementSpec.note(
                        "e-0-1-3", 2.0, 1.0, Map.of("pitch", "E4"), RecognitionStatus.RECOGNIZED),
                    ElementSpec.note(
                        "e-0-1-4", 3.0, 1.0, Map.of("pitch", "F4"), RecognitionStatus.UNCERTAIN))));
    UUID m1Id = draftSeeded.measures().get(0).getId();
    final UUID uncertain1Id = draftSeeded.elements().get(1).getId();

    // 1. GET /api/v1/score-versions/{V} -> readiness: NEEDS_REVIEW, uncertainElementCount: 2.
    mvc.perform(get("/api/v1/score-versions/" + v).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.readiness").value("NEEDS_REVIEW"))
        .andExpect(jsonPath("$.uncertainElementCount").value(2));

    // 2. L POST /api/v1/measures/{M1}/exclude -> 200, isExcluded: true.
    mvc.perform(post("/api/v1/measures/" + m1Id + "/exclude").with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.measureId").value(m1Id.toString()))
        .andExpect(jsonPath("$.isExcluded").value(true));
    assertThat(measures.findById(m1Id).orElseThrow().isExcluded()).isTrue();

    // 3. L POST /api/v1/measures/{M1}/include -> 200, isExcluded: false.
    mvc.perform(post("/api/v1/measures/" + m1Id + "/include").with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.measureId").value(m1Id.toString()))
        .andExpect(jsonPath("$.isExcluded").value(false));
    assertThat(measures.findById(m1Id).orElseThrow().isExcluded()).isFalse();

    // 4. Other manager C POST /api/v1/measures/{M1}/exclude -> 403; M1 remains included.
    mvc.perform(post("/api/v1/measures/" + m1Id + "/exclude").with(bearer(conductor.accessToken())))
        .andExpect(status().isForbidden());
    assertThat(measures.findById(m1Id).orElseThrow().isExcluded()).isFalse();

    // 5. L POST /api/v1/measures/{MA}/exclude on active version -> 409 NOT_DRAFT; MA unchanged.
    mvc.perform(post("/api/v1/measures/" + maId + "/exclude").with(bearer(leader.accessToken())))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("NOT_DRAFT"))
        .andExpect(jsonPath("$.type").value("https://orchi.app/problems/not-draft"));
    assertThat(measures.findById(maId).orElseThrow().isExcluded()).isFalse();

    // 6. PATCH one UNCERTAIN element -> uncertainElementCount drops to 1 (still NEEDS_REVIEW).
    mvc.perform(
            patch("/api/v1/music-elements/" + uncertain1Id)
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"valuePayload\":{\"pitch\":\"D#4\"}}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.recognitionStatus").value("CORRECTED"));

    mvc.perform(get("/api/v1/score-versions/" + v).with(bearer(leader.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.readiness").value("NEEDS_REVIEW"))
        .andExpect(jsonPath("$.uncertainElementCount").value(1));
  }
}
