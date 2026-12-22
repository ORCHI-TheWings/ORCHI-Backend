package com.thewings.orchi.notation.accompaniment;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.infra.s3.StorageProperties;
import com.thewings.orchi.notation.AccompanimentPart;
import com.thewings.orchi.notation.AvailabilityStatus;
import com.thewings.orchi.score.ScoreVersionTestHelper;
import com.thewings.orchi.support.AccompanimentFixtures;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.OrgFixtures;
import com.thewings.orchi.support.ScoreFixtures;
import com.thewings.orchi.support.StorageFixtures;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-51: accompaniment parts are read-only and include presigned download URLs iff AVAILABLE. */
class AccompanimentReadIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired AccompanimentPartRepository accompanimentParts;
  @Autowired S3Client s3Client;
  @Autowired StorageProperties storageProperties;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;
  AccompanimentFixtures accompaniments;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    accompaniments =
        new AccompanimentFixtures(
            accompanimentParts, new StorageFixtures(s3Client, storageProperties));
  }

  /**
   * AT-51: empty array initially; after seeding SP1 AVAILABLE and SP2 PENDING, AVAILABLE carries
   * playbackDataRef + presigned downloadUrl + downloadUrlExpiresAt while PENDING has all three
   * null; single GET returns 200; POST is rejected with 404 or 405.
   */
  @Test
  void readOnlyWithUrlWhenAvailable() throws Exception {
    Account conductor = auth.newAccount("conductor");
    Account leader = auth.newAccount("leader");
    Account member = auth.newAccount("member");

    UUID root = org.createOrchestra(conductor, "R");
    UUID part = org.createSubGroup(conductor, root, "P", leader.userId());
    org.addMember(leader, part, member.userId());

    UUID scoreId = scores.createScore(leader, part, "S");
    UUID sp1 = scores.createScorePart(leader, scoreId, "1st");
    UUID sp2 = scores.createScorePart(leader, scoreId, "2nd");
    UUID va = versions.createAndPublishFirst(leader, scoreId);

    // 1. Initially no accompaniment rows -> 200, [].
    mvc.perform(
            get("/api/v1/score-versions/" + va + "/accompaniment-parts")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(content().json("[]"));

    // 2. Seed SP1 AVAILABLE (with playback key) and SP2 PENDING, then list again.
    String sp1Key = "accompaniment/" + va + "/" + sp1 + ".mid";
    final AccompanimentPart seededSp1 =
        accompaniments.seed(va, sp1, AvailabilityStatus.AVAILABLE, sp1Key);
    final AccompanimentPart seededSp2 = accompaniments.seed(va, sp2, AvailabilityStatus.PENDING);

    String listBody =
        mvc.perform(
                get("/api/v1/score-versions/" + va + "/accompaniment-parts")
                    .with(bearer(member.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode list = objectMapper.readTree(listBody);
    assertThat(list.isArray()).isTrue();
    assertThat(list).hasSize(2);

    Map<String, JsonNode> byPartId = new HashMap<>();
    for (JsonNode item : list) {
      byPartId.put(item.get("scorePartId").asString(), item);
    }

    JsonNode sp1Item = byPartId.get(sp1.toString());
    assertThat(sp1Item).isNotNull();
    assertThat(sp1Item.get("accompanimentId").asString()).isEqualTo(seededSp1.getId().toString());
    assertThat(sp1Item.get("versionId").asString()).isEqualTo(va.toString());
    assertThat(sp1Item.get("availabilityStatus").asString()).isEqualTo("AVAILABLE");
    assertThat(sp1Item.get("playbackDataRef").asString()).isEqualTo(sp1Key);
    assertThat(sp1Item.get("downloadUrl").isString()).isTrue();
    URI downloadUri = URI.create(sp1Item.get("downloadUrl").asString());
    assertThat(downloadUri.getScheme()).isIn("http", "https");
    String expiresAtText = sp1Item.get("downloadUrlExpiresAt").asString();
    assertThat(expiresAtText).endsWith("Z");
    assertThat(Instant.parse(expiresAtText)).isNotNull();

    // Verify presigned GET URL actually serves the seeded playback bytes from MinIO.
    HttpResponse<byte[]> downloadResponse =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(downloadUri).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
    assertThat(downloadResponse.statusCode()).isEqualTo(200);
    assertThat(downloadResponse.body()).isNotEmpty();

    JsonNode sp2Item = byPartId.get(sp2.toString());
    assertThat(sp2Item).isNotNull();
    assertThat(sp2Item.get("accompanimentId").asString()).isEqualTo(seededSp2.getId().toString());
    assertThat(sp2Item.get("versionId").asString()).isEqualTo(va.toString());
    assertThat(sp2Item.get("availabilityStatus").asString()).isEqualTo("PENDING");
    assertThat(sp2Item.get("playbackDataRef").isNull()).isTrue();
    assertThat(sp2Item.get("downloadUrl").isNull()).isTrue();
    assertThat(sp2Item.get("downloadUrlExpiresAt").isNull()).isTrue();

    // 3. GET /api/v1/accompaniment-parts/{SP1 accompanimentId} -> 200 with full fields.
    mvc.perform(
            get("/api/v1/accompaniment-parts/" + seededSp1.getId())
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accompanimentId").value(seededSp1.getId().toString()))
        .andExpect(jsonPath("$.versionId").value(va.toString()))
        .andExpect(jsonPath("$.scorePartId").value(sp1.toString()))
        .andExpect(jsonPath("$.availabilityStatus").value("AVAILABLE"))
        .andExpect(jsonPath("$.playbackDataRef").value(sp1Key))
        .andExpect(jsonPath("$.downloadUrl").isString())
        .andExpect(jsonPath("$.downloadUrlExpiresAt").isString());

    // Also verify single GET on PENDING row has null playbackDataRef/downloadUrl/expiresAt.
    mvc.perform(
            get("/api/v1/accompaniment-parts/" + seededSp2.getId())
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.availabilityStatus").value("PENDING"))
        .andExpect(jsonPath("$.playbackDataRef").value(nullValue()))
        .andExpect(jsonPath("$.downloadUrl").value(nullValue()))
        .andExpect(jsonPath("$.downloadUrlExpiresAt").value(nullValue()));

    // 4. POST /api/v1/score-versions/{VA}/accompaniment-parts -> 404 or 405; rows unchanged.
    MockHttpServletResponse postResponse =
        mvc.perform(
                post("/api/v1/score-versions/" + va + "/accompaniment-parts")
                    .with(bearer(member.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{}"))
            .andReturn()
            .getResponse();
    assertThat(postResponse.getStatus()).isIn(404, 405);
    assertThat(accompanimentParts.findByVersionIdOrderByIdAsc(va)).hasSize(2);

    // UNAVAILABLE accompaniment part also has null playbackDataRef/downloadUrl/expiresAt.
    AccompanimentPart seededUnavail = accompaniments.seed(va, sp2, AvailabilityStatus.UNAVAILABLE);
    mvc.perform(
            get("/api/v1/accompaniment-parts/" + seededUnavail.getId())
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.availabilityStatus").value("UNAVAILABLE"))
        .andExpect(jsonPath("$.playbackDataRef").value(nullValue()))
        .andExpect(jsonPath("$.downloadUrl").value(nullValue()))
        .andExpect(jsonPath("$.downloadUrlExpiresAt").value(nullValue()));

    // Outsider cannot view VA's accompaniment parts (404).
    Account outsider = auth.newAccount("outsider");
    mvc.perform(
            get("/api/v1/score-versions/" + va + "/accompaniment-parts")
                .with(bearer(outsider.accessToken())))
        .andExpect(status().isNotFound());
    mvc.perform(
            get("/api/v1/accompaniment-parts/" + seededSp1.getId())
                .with(bearer(outsider.accessToken())))
        .andExpect(status().isNotFound());
  }
}
