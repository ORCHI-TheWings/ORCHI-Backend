package com.thewings.orci.ops;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.account.retention.AccountPurgeStep;
import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.common.retention.PurgeStep;
import com.thewings.orci.common.storage.ObjectStore;
import com.thewings.orci.infra.s3.StorageProperties;
import com.thewings.orci.jobs.EventResult;
import com.thewings.orci.jobs.JobError;
import com.thewings.orci.jobs.JobEvent;
import com.thewings.orci.jobs.JobEventType;
import com.thewings.orci.jobs.JobService;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.ProcessingJob;
import com.thewings.orci.notation.Annotation;
import com.thewings.orci.notation.AnnotationType;
import com.thewings.orci.notation.AnnotationVisibility;
import com.thewings.orci.notation.AvailabilityStatus;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElement;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.notation.RecognitionStatus;
import com.thewings.orci.notation.accompaniment.AccompanimentPartRepository;
import com.thewings.orci.notation.annotation.AnnotationRepository;
import com.thewings.orci.score.ScoreFile;
import com.thewings.orci.score.ScoreFileRepository;
import com.thewings.orci.score.ScoreVersionTestHelper;
import com.thewings.orci.score.retention.ScorePurgeStep;
import com.thewings.orci.score.version.ScoreVersionService;
import com.thewings.orci.support.AccompanimentFixtures;
import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.JobFixtures;
import com.thewings.orci.support.NotationJsonFixtures;
import com.thewings.orci.support.NotationJsonFixtures.Artifact;
import com.thewings.orci.support.OrgFixtures;
import com.thewings.orci.support.PracticeFixtures;
import com.thewings.orci.support.RecognitionFixtures;
import com.thewings.orci.support.RecognitionFixtures.ElementSpec;
import com.thewings.orci.support.RecognitionFixtures.MeasureSpec;
import com.thewings.orci.support.RecognitionFixtures.Result;
import com.thewings.orci.support.RecognitionFixtures.Spec;
import com.thewings.orci.support.ScoreFixtures;
import com.thewings.orci.support.StorageFixtures;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-07, AT-64, AT-65, AT-66, AT-67 and AT-83: 14-day retention cleanup across all packages and
 * object storage.
 */
@TestPropertySource(properties = "orci.ops.scheduling-enabled=false")
class RetentionPurgeIT extends IntegrationTestBase {

  private static final byte[] PNG_SIGNATURE =
      new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

  private final HttpClient http = HttpClient.newHttpClient();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper objectMapper;
  @Autowired ObjectStore objectStore;
  @Autowired S3Client s3Client;
  @Autowired StorageProperties storageProperties;
  @Autowired MeasureRepository measures;
  @Autowired MusicElementRepository elements;
  @Autowired AccompanimentPartRepository accompanimentParts;
  @Autowired AnnotationRepository annotations;
  @Autowired ScoreVersionService versionService;
  @Autowired ScoreFileRepository scoreFiles;
  @Autowired JobService jobService;
  @Autowired JsonPayloads jsonPayloads;
  @Autowired NamedParameterJdbcTemplate jdbc;
  @Autowired DataSource dataSource;
  @Autowired Clock clock;
  @Autowired RetentionProperties retentionProperties;
  @Autowired PgAdvisoryLock advisoryLock;
  @Autowired ScorePurgeStep scorePurgeStep;
  @Autowired AccountPurgeStep accountPurgeStep;
  @Autowired RetentionCleanupJob retentionCleanupJob;

  AuthFixtures auth;
  OrgFixtures org;
  ScoreFixtures scores;
  ScoreVersionTestHelper versions;
  StorageFixtures storage;
  JobFixtures jobs;
  RecognitionFixtures recognition;
  AccompanimentFixtures accompaniments;
  PracticeFixtures practice;

  @BeforeEach
  void setUp() {
    auth = new AuthFixtures(mvc, objectMapper);
    org = new OrgFixtures(mvc, objectMapper);
    scores = new ScoreFixtures(mvc, objectMapper);
    versions = new ScoreVersionTestHelper(mvc, objectMapper);
    storage = new StorageFixtures(s3Client, storageProperties);
    jobs = new JobFixtures(jobService, storage);
    recognition = new RecognitionFixtures(measures, elements, jobService, jsonPayloads);
    accompaniments = new AccompanimentFixtures(accompanimentParts, storage);
    practice = new PracticeFixtures(mvc, objectMapper);
  }

  /**
   * AT-64: discarded draft D15 (T-15d) is completely purged along with its files, measures,
   * elements, annotations, accompaniment parts, processing jobs, outbox rows and S3 objects; D13
   * (T-13d) stays intact; a second run is idempotent.
   */
  @Test
  void discardedDraftPurgedAfterFourteenDays() throws Exception {
    Account leader = auth.newAccount("at64-leader");
    UUID groupId = org.createOrchestra(leader, "AT64-Orch");

    // Draft D15 (expired: T - 15 days).
    UUID score15 = scores.createScore(leader, groupId, "Score15");
    UUID part15 = scores.createScorePart(leader, score15, "Part15");
    UUID d15 = versions.createFirstDraft(leader, score15);
    final String d15FileUri = uploadAndRegisterPng(leader, d15);
    Result d15Loaded =
        recognition.complete(
            d15,
            Spec.of(
                MeasureSpec.of(
                    part15,
                    "m15-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e15-1", 0.0, 1.0, Map.of("pitch", "C4"), RecognitionStatus.RECOGNIZED))));
    createSharedAnnotation(leader, d15, d15Loaded.measures().get(0).getId());
    final String d15AccompRef =
        accompaniments.seed(d15, part15, AvailabilityStatus.AVAILABLE).getPlaybackDataRef();
    versions.discard(leader, d15);
    setVersionStatusChangedAt(d15, NOW.minus(Duration.ofDays(15)));

    // Draft D13 (not expired: T - 13 days).
    UUID score13 = scores.createScore(leader, groupId, "Score13");
    UUID part13 = scores.createScorePart(leader, score13, "Part13");
    UUID d13 = versions.createFirstDraft(leader, score13);
    final String d13FileUri = uploadAndRegisterPng(leader, d13);
    Result d13Loaded =
        recognition.complete(
            d13,
            Spec.of(
                MeasureSpec.of(
                    part13,
                    "m13-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e13-1", 0.0, 1.0, Map.of("pitch", "D4"), RecognitionStatus.RECOGNIZED))));
    createSharedAnnotation(leader, d13, d13Loaded.measures().get(0).getId());
    final String d13AccompRef =
        accompaniments.seed(d13, part13, AvailabilityStatus.AVAILABLE).getPlaybackDataRef();
    versions.discard(leader, d13);
    setVersionStatusChangedAt(d13, NOW.minus(Duration.ofDays(13)));

    // Sanity check before purge.
    assertThat(objectStore.head(d15FileUri)).isPresent();
    assertThat(objectStore.head(d15AccompRef)).isPresent();
    assertThat(
            count(
                "job_outbox",
                "job_id IN (SELECT job_id FROM processing_job WHERE version_id = :id)",
                d15))
        .isGreaterThan(0);

    final long d13FilesBefore = count("score_file", "version_id = :id", d13);
    final long d13MeasuresBefore = count("measure", "version_id = :id", d13);
    final long d13ElementsBefore =
        count(
            "music_element",
            "measure_id IN (SELECT measure_id FROM measure WHERE version_id = :id)",
            d13);
    final long d13AnnotationsBefore = count("annotation", "version_id = :id", d13);
    final long d13AccompBefore = count("accompaniment_part", "version_id = :id", d13);
    final long d13JobsBefore = count("processing_job", "version_id = :id", d13);
    final long d13OutboxBefore =
        count(
            "job_outbox",
            "job_id IN (SELECT job_id FROM processing_job WHERE version_id = :id)",
            d13);
    final List<String> d13RecognitionKeysBefore = objectStore.listKeys("recognition/" + d13 + "/");

    // 1st run.
    retentionCleanupJob.runOnce();

    // D15 completely gone from DB and storage.
    assertThat(count("score_version", "version_id = :id", d15)).isZero();
    assertThat(count("score_file", "version_id = :id", d15)).isZero();
    assertThat(count("measure", "version_id = :id", d15)).isZero();
    assertThat(
            count(
                "music_element",
                "measure_id IN (SELECT measure_id FROM measure WHERE version_id = :id)",
                d15))
        .isZero();
    assertThat(count("annotation", "version_id = :id", d15)).isZero();
    assertThat(count("accompaniment_part", "version_id = :id", d15)).isZero();
    assertThat(count("processing_job", "version_id = :id", d15)).isZero();
    assertThat(objectStore.head(d15FileUri)).isEmpty();
    assertThat(objectStore.head(d15AccompRef)).isEmpty();
    assertThat(objectStore.listKeys("recognition/" + d15 + "/")).isEmpty();

    // D13 completely untouched.
    assertD13Intact(
        d13,
        d13FileUri,
        d13AccompRef,
        d13FilesBefore,
        d13MeasuresBefore,
        d13ElementsBefore,
        d13AnnotationsBefore,
        d13AccompBefore,
        d13JobsBefore,
        d13OutboxBefore,
        d13RecognitionKeysBefore);

    // 2nd run is idempotent with no exception.
    retentionCleanupJob.runOnce();

    assertThat(count("score_version", "version_id = :id", d15)).isZero();
    assertD13Intact(
        d13,
        d13FileUri,
        d13AccompRef,
        d13FilesBefore,
        d13MeasuresBefore,
        d13ElementsBefore,
        d13AnnotationsBefore,
        d13AccompBefore,
        d13JobsBefore,
        d13OutboxBefore,
        d13RecognitionKeysBefore);
  }

  /**
   * AT-65: SUPERSEDED version VS (T-15d) referenced by an active user's session keeps its version,
   * measures, elements, ScorePart, Score and PartGroup rows, deletes its annotations and ScoreFile
   * rows, keeps its PDF_EXPORT job row with resultRef cleared to null and deletes the PDF object;
   * unreferenced SUPERSEDED version VU (T-15d) is completely removed; session owner can still read
   * VS's measures with HTTP 200.
   */
  @Test
  void referencedVersionKeepsStructureRows() throws Exception {
    Account leader = auth.newAccount("at65-leader");
    Account member = auth.newAccount("at65-member");
    UUID groupId = org.createOrchestra(leader, "AT65-Orch");
    org.addMember(leader, groupId, member.userId());

    // Score S1 with two parts; VS -> superseded by VS2; session references VS.
    UUID score1 = scores.createScore(leader, groupId, "AT65-S1");
    UUID part1 = scores.createScorePart(leader, score1, "Violin 1");
    UUID part2 = scores.createScorePart(leader, score1, "Violin 2");

    UUID vs = versions.createFirstDraft(leader, score1);
    uploadAndRegisterPng(leader, vs);
    Result vsLoaded =
        recognition.complete(
            vs,
            Spec.of(
                MeasureSpec.of(
                    part1,
                    "vs-m1",
                    "1",
                    1,
                    ElementSpec.note(
                        "vs-e1", 0.0, 1.0, Map.of("pitch", "E4"), RecognitionStatus.RECOGNIZED)),
                MeasureSpec.of(
                    part2,
                    "vs-m2",
                    "1",
                    1,
                    ElementSpec.note(
                        "vs-e2", 0.0, 1.0, Map.of("pitch", "G4"), RecognitionStatus.RECOGNIZED))));
    createSharedAnnotation(leader, vs, vsLoaded.measures().get(0).getId());
    versions.publish(leader, vs);

    // Succeed a PDF_EXPORT job on VS.
    UUID pdfJobId = requestPdfExport(member, vs);
    String pdfKey = "exports/" + vs + "/" + pdfJobId + ".pdf";
    jobs.succeedPdf(pdfJobId, pdfKey);
    assertThat(objectStore.head(pdfKey)).isPresent();

    // Active user starts & ends a practice session referencing VS.
    practice.createCompletedSession(
        member, vs, part1, NOW.minus(Duration.ofHours(2)), NOW.minus(Duration.ofHours(1)));

    // Save VS2 so VS becomes SUPERSEDED.
    versions.saveNextVersion(leader, vs);

    Instant fifteenDaysAgo = NOW.minus(Duration.ofDays(15));
    setVersionStatusChangedAt(vs, fifteenDaysAgo);
    setJobTimestamps(pdfJobId, fifteenDaysAgo);
    for (ProcessingJob job : jobService.list(vs, PageRequest.of(0, 20))) {
      setJobTimestamps(job.getId(), fifteenDaysAgo);
    }

    // Score S2 with unreferenced SUPERSEDED version VU.
    UUID score2 = scores.createScore(leader, groupId, "AT65-S2");
    UUID partU = scores.createScorePart(leader, score2, "Cello");
    UUID vu = versions.createFirstDraft(leader, score2);
    uploadAndRegisterPng(leader, vu);
    Result vuLoaded =
        recognition.complete(
            vu,
            Spec.of(
                MeasureSpec.of(
                    partU,
                    "vu-m1",
                    "1",
                    1,
                    ElementSpec.note(
                        "vu-e1", 0.0, 1.0, Map.of("pitch", "C3"), RecognitionStatus.RECOGNIZED))));
    createSharedAnnotation(leader, vu, vuLoaded.measures().get(0).getId());
    versions.publish(leader, vu);
    final UUID vu2 = versions.saveNextVersion(leader, vu);
    setVersionStatusChangedAt(vu, fifteenDaysAgo);

    long vsMeasuresBefore = count("measure", "version_id = :id", vs);
    final long vsElementsBefore =
        count(
            "music_element",
            "measure_id IN (SELECT measure_id FROM measure WHERE version_id = :id)",
            vs);

    // Execute retention purge.
    retentionCleanupJob.runOnce();

    // VS structure rows kept: version, measures, elements, all score parts, score, part group.
    assertThat(count("score_version", "version_id = :id", vs)).isEqualTo(1L);
    assertThat(count("measure", "version_id = :id", vs)).isEqualTo(vsMeasuresBefore);
    assertThat(
            count(
                "music_element",
                "measure_id IN (SELECT measure_id FROM measure WHERE version_id = :id)",
                vs))
        .isEqualTo(vsElementsBefore);
    assertThat(count("score_part", "score_id = :id", score1)).isEqualTo(2L);
    assertThat(count("score", "score_id = :id", score1)).isEqualTo(1L);
    assertThat(count("part_group", "group_id = :id", groupId)).isEqualTo(1L);

    // VS Layer 1 content rows removed: annotations & ScoreFile.
    assertThat(count("annotation", "version_id = :id", vs)).isZero();
    assertThat(count("score_file", "version_id = :id", vs)).isZero();

    // VS PDF job row kept, resultRef cleared to null, PDF object removed from storage.
    ProcessingJob afterPdfJob = jobService.get(pdfJobId);
    assertThat(afterPdfJob.getResultRef()).isNull();
    assertThat(objectStore.head(pdfKey)).isEmpty();

    // VU completely purged (version, measures, elements, annotations, files, jobs) and VS2's
    // base_version_id nulled where VU was purged.
    assertThat(count("score_version", "version_id = :id", vu)).isZero();
    assertThat(count("measure", "version_id = :id", vu)).isZero();
    assertThat(
            count(
                "music_element",
                "measure_id IN (SELECT measure_id FROM measure WHERE version_id = :id)",
                vu))
        .isZero();
    assertThat(count("annotation", "version_id = :id", vu)).isZero();
    assertThat(count("score_file", "version_id = :id", vu)).isZero();
    assertThat(count("processing_job", "version_id = :id", vu)).isZero();
    UUID vu2Base =
        jdbc.queryForObject(
            "SELECT base_version_id FROM score_version WHERE version_id = :id",
            new MapSqlParameterSource("id", vu2),
            UUID.class);
    assertThat(vu2Base).isNull();

    // Session owner can still query VS's measures -> 200 OK.
    mvc.perform(
            get("/api/v1/score-versions/" + vs + "/measures").with(bearer(member.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value((int) vsMeasuresBefore));
  }

  /**
   * AT-66: a shared S3 original F referenced by both an expired discarded draft VP and an active
   * version VK is kept after purging VP, and deleted only once VK is also purged.
   */
  @Test
  void sharedOriginalDeletedOnlyWithLastReference() throws Exception {
    Account leader = auth.newAccount("at66-leader");
    UUID groupId = org.createOrchestra(leader, "AT66-Solo");
    UUID scoreId = scores.createScore(leader, groupId, "AT66-Score");
    UUID partId = scores.createScorePart(leader, scoreId, "Flute");

    UUID vk = versions.createFirstDraft(leader, scoreId);
    final String sharedUri = uploadAndRegisterPng(leader, vk);
    recognition.complete(
        vk,
        Spec.of(
            MeasureSpec.of(
                partId,
                "k-m1",
                "1",
                1,
                ElementSpec.note(
                    "k-e1", 0.0, 1.0, Map.of("pitch", "A4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, vk);

    // Derive VP from VK (shares the same file_uri F), then discard VP and backdate to T-15d.
    UUID vp = versionService.deriveScoreVersion(leader.userId(), vk, null);
    versions.discard(leader, vp);
    setVersionStatusChangedAt(vp, NOW.minus(Duration.ofDays(15)));

    assertThat(scoreFiles.findByVersionIdOrderByFileOrderAsc(vp))
        .extracting(ScoreFile::getFileUri)
        .containsExactly(sharedUri);
    assertThat(scoreFiles.findByVersionIdOrderByFileOrderAsc(vk))
        .extracting(ScoreFile::getFileUri)
        .containsExactly(sharedUri);
    assertThat(objectStore.head(sharedUri)).isPresent();

    // Step 1: purge VP -> VP's ScoreFile row gone, VK's ScoreFile row and object F remain.
    retentionCleanupJob.runOnce();

    assertThat(count("score_file", "version_id = :id", vp)).isZero();
    assertThat(count("score_version", "version_id = :id", vp)).isZero();
    assertThat(count("score_file", "version_id = :id", vk)).isEqualTo(1L);
    assertThat(objectStore.head(sharedUri)).isPresent();

    // Step 2: discard VK's owning group (sets group & VK to DISCARDED), backdate to T-15d, purge.
    org.deleteGroup(leader, groupId);
    Instant fifteenDaysAgo = NOW.minus(Duration.ofDays(15));
    setGroupStatusChangedAt(groupId, fifteenDaysAgo);
    setVersionStatusChangedAt(vk, fifteenDaysAgo);
    jdbc.update(
        "UPDATE membership SET status_changed_at = :at WHERE group_id = :groupId",
        new MapSqlParameterSource()
            .addValue("at", OffsetDateTime.ofInstant(fifteenDaysAgo, ZoneOffset.UTC))
            .addValue("groupId", groupId));

    retentionCleanupJob.runOnce();

    assertThat(count("score_file", "version_id = :id", vk)).isZero();
    assertThat(objectStore.head(sharedUri)).isEmpty();
    assertThat(count("score_version", "version_id = :id", vk)).isZero();
    assertThat(count("score_part", "score_id = :id", scoreId)).isZero();
    assertThat(count("score", "score_id = :id", scoreId)).isZero();
    assertThat(count("part_group", "group_id = :id", groupId)).isZero();
  }

  /**
   * AT-67: withdrawn user W (T-15d) loses sessions/runs/feedbacks/reports while keeping the User
   * row; withdrawn user X (T-13d) keeps sessions; T-15d WITHDRAWN membership is purged while T-13d
   * stays; refresh tokens revoked or expired before the 14-day cutoff are purged while active valid
   * tokens remain.
   */
  @Test
  void withdrawnUsersResultsAndMembershipsPurged() throws Exception {
    Account leader = auth.newAccount("at67-leader");
    Account userW = auth.newAccount("at67-w");
    Account userX = auth.newAccount("at67-x");
    Account member15 = auth.newAccount("at67-m15");
    Account member13 = auth.newAccount("at67-m13");

    UUID groupId = org.createOrchestra(leader, "AT67-Orch");
    org.addMember(leader, groupId, userW.userId());
    org.addMember(leader, groupId, userX.userId());
    final UUID m15Id = org.addMember(leader, groupId, member15.userId());
    final UUID m13Id = org.addMember(leader, groupId, member13.userId());

    UUID scoreId = scores.createScore(leader, groupId, "AT67-Score");
    UUID partId = scores.createScorePart(leader, scoreId, "Clarinet");
    UUID versionId = versions.createFirstDraft(leader, scoreId);
    Result loaded =
        recognition.complete(
            versionId,
            Spec.of(
                MeasureSpec.of(
                    partId,
                    "m67-1",
                    "1",
                    1,
                    ElementSpec.note(
                        "e67-1", 0.0, 1.0, Map.of("pitch", "F4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(leader, versionId);
    Measure measure = loaded.measures().get(0);
    MusicElement element = loaded.elements().get(0);

    // User W: 2 sessions with runs, feedbacks and reports; then withdraw at T-15d.
    final UUID sessionW1 =
        createCompletedSessionWithRunAndFeedback(userW, versionId, partId, measure, element, 3);
    final UUID sessionW2 =
        createCompletedSessionWithRunAndFeedback(userW, versionId, partId, measure, element, 2);
    mvc.perform(
            post("/api/v1/users/" + userW.userId() + "/withdraw").with(bearer(userW.accessToken())))
        .andExpect(status().isOk());
    setUserStatusChangedAt(userW.userId(), NOW.minus(Duration.ofDays(15)));

    // User X: 1 session with run, feedback and report; then withdraw at T-13d.
    final UUID sessionX =
        createCompletedSessionWithRunAndFeedback(userX, versionId, partId, measure, element, 4);
    mvc.perform(
            post("/api/v1/users/" + userX.userId() + "/withdraw").with(bearer(userX.accessToken())))
        .andExpect(status().isOk());
    setUserStatusChangedAt(userX.userId(), NOW.minus(Duration.ofDays(13)));

    // Two WITHDRAWN memberships: M15 (T-15d) and M13 (T-13d).
    mvc.perform(
            post("/api/v1/memberships/" + m15Id + "/leave").with(bearer(member15.accessToken())))
        .andExpect(status().isOk());
    setMembershipStatusChangedAt(m15Id, NOW.minus(Duration.ofDays(15)));

    mvc.perform(
            post("/api/v1/memberships/" + m13Id + "/leave").with(bearer(member13.accessToken())))
        .andExpect(status().isOk());
    setMembershipStatusChangedAt(m13Id, NOW.minus(Duration.ofDays(13)));

    // Revoked refresh token (T-15d) and expired refresh token (unrevoked, T-15d).
    AuthFixtures.Tokens revokedPair = auth.login(leader.email(), leader.password());
    mvc.perform(
            post("/api/v1/auth/logout")
                .with(bearer(revokedPair.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(auth.json(Map.of("refreshToken", revokedPair.refreshToken()))))
        .andExpect(status().isNoContent());
    final String revokedHash = AuthFixtures.refreshTokenHash(revokedPair.refreshToken());
    setRefreshTokenRevokedAt(revokedHash, NOW.minus(Duration.ofDays(15)));

    AuthFixtures.Tokens expiredPair = auth.login(leader.email(), leader.password());
    final String expiredHash = AuthFixtures.refreshTokenHash(expiredPair.refreshToken());
    setRefreshTokenExpiresAt(expiredHash, NOW.minus(Duration.ofDays(15)));

    final String activeLeaderRefreshHash = AuthFixtures.refreshTokenHash(leader.refreshToken());

    // Record W's and X's feedback and report IDs before purge for direct PK assertions.
    final List<UUID> feedbackIdsW =
        jdbc.queryForList(
            "SELECT cf.feedback_id FROM comprehensive_feedback cf"
                + " JOIN practice_run pr ON cf.run_id = pr.run_id"
                + " WHERE pr.session_id IN (:s1, :s2)",
            new MapSqlParameterSource().addValue("s1", sessionW1).addValue("s2", sessionW2),
            UUID.class);
    final List<UUID> reportIdsW =
        jdbc.queryForList(
            "SELECT report_id FROM practice_report WHERE session_id IN (:s1, :s2)",
            new MapSqlParameterSource().addValue("s1", sessionW1).addValue("s2", sessionW2),
            UUID.class);
    final List<UUID> feedbackIdsX =
        jdbc.queryForList(
            "SELECT cf.feedback_id FROM comprehensive_feedback cf"
                + " JOIN practice_run pr ON cf.run_id = pr.run_id"
                + " WHERE pr.session_id = :id",
            new MapSqlParameterSource("id", sessionX),
            UUID.class);
    final List<UUID> reportIdsX =
        jdbc.queryForList(
            "SELECT report_id FROM practice_report WHERE session_id = :id",
            new MapSqlParameterSource("id", sessionX),
            UUID.class);

    // Sanity checks before purge.
    assertThat(count("practice_session", "user_id = :id", userW.userId())).isEqualTo(2L);
    assertThat(count("practice_run", "session_id IN (:s1, :s2)", sessionW1, sessionW2))
        .isEqualTo(2L);
    assertThat(feedbackIdsW).hasSize(2);
    assertThat(reportIdsW).hasSize(2);
    assertThat(feedbackIdsX).hasSize(1);
    assertThat(reportIdsX).hasSize(1);
    assertThat(countByHash(revokedHash)).isEqualTo(1L);
    assertThat(countByHash(expiredHash)).isEqualTo(1L);

    retentionCleanupJob.runOnce();

    // W's sessions, runs, feedbacks and reports are gone (direct PK checks independent of
    // sessions/runs); W's User row stays.
    assertThat(count("practice_session", "user_id = :id", userW.userId())).isZero();
    assertThat(count("practice_run", "session_id IN (:s1, :s2)", sessionW1, sessionW2)).isZero();
    assertThat(countByIds("comprehensive_feedback", "feedback_id", feedbackIdsW)).isZero();
    assertThat(countByIds("practice_report", "report_id", reportIdsW)).isZero();
    assertThat(count("users", "user_id = :id", userW.userId())).isEqualTo(1L);

    // X's session, run, feedback and report stay.
    assertThat(count("practice_session", "session_id = :id", sessionX)).isEqualTo(1L);
    assertThat(count("practice_run", "session_id = :id", sessionX)).isEqualTo(1L);
    assertThat(countByIds("comprehensive_feedback", "feedback_id", feedbackIdsX)).isEqualTo(1L);
    assertThat(countByIds("practice_report", "report_id", reportIdsX)).isEqualTo(1L);

    // T-15d withdrawn membership purged; T-13d stays.
    assertThat(count("membership", "membership_id = :id", m15Id)).isZero();
    assertThat(count("membership", "membership_id = :id", m13Id)).isEqualTo(1L);

    // Revoked and expired refresh tokens past cutoff purged; active leader token stays.
    assertThat(countByHash(revokedHash)).isZero();
    assertThat(countByHash(expiredHash)).isZero();
    assertThat(countByHash(activeLeaderRefreshHash)).isEqualTo(1L);
  }

  /**
   * AT-07: refresh tokens are purged only when {@code revoked_at <= cutoff} or {@code expires_at <=
   * cutoff} (cutoff = T-14d); tokens revoked at T-13d, expired at T-1d, or still valid stay intact.
   */
  @Test
  void refreshTokensPurgedOnlyBeforeCutoff() throws Exception {
    assertThat(retentionProperties.period()).isEqualTo(Duration.ofDays(14));

    Account user = auth.newAccount("at07-user");
    final String validHash = AuthFixtures.refreshTokenHash(user.refreshToken());

    // Revoked at T-15d (before cutoff -> purged).
    AuthFixtures.Tokens revoked15 = auth.login(user.email(), user.password());
    logoutRefreshToken(revoked15);
    final String revoked15Hash = AuthFixtures.refreshTokenHash(revoked15.refreshToken());
    setRefreshTokenRevokedAt(revoked15Hash, NOW.minus(Duration.ofDays(15)));

    // Revoked at T-13d (after cutoff -> kept).
    AuthFixtures.Tokens revoked13 = auth.login(user.email(), user.password());
    logoutRefreshToken(revoked13);
    final String revoked13Hash = AuthFixtures.refreshTokenHash(revoked13.refreshToken());
    setRefreshTokenRevokedAt(revoked13Hash, NOW.minus(Duration.ofDays(13)));

    // Expired at T-15d, unrevoked (before cutoff -> purged).
    AuthFixtures.Tokens expired15 = auth.login(user.email(), user.password());
    final String expired15Hash = AuthFixtures.refreshTokenHash(expired15.refreshToken());
    setRefreshTokenExpiresAt(expired15Hash, NOW.minus(Duration.ofDays(15)));

    // Expired at T-1d, unrevoked (after cutoff -> kept).
    AuthFixtures.Tokens expired1 = auth.login(user.email(), user.password());
    final String expired1Hash = AuthFixtures.refreshTokenHash(expired1.refreshToken());
    setRefreshTokenExpiresAt(expired1Hash, NOW.minus(Duration.ofDays(1)));

    // Sanity check: all 5 tokens present before purge.
    assertThat(count("refresh_token", "user_id = :id", user.userId())).isEqualTo(5L);
    assertThat(countByHash(revoked15Hash)).isEqualTo(1L);
    assertThat(countByHash(revoked13Hash)).isEqualTo(1L);
    assertThat(countByHash(expired15Hash)).isEqualTo(1L);
    assertThat(countByHash(expired1Hash)).isEqualTo(1L);
    assertThat(countByHash(validHash)).isEqualTo(1L);

    retentionCleanupJob.runOnce();

    // Only revoked T-15d and expired T-15d are removed; the other 3 remain.
    assertThat(countByHash(revoked15Hash)).isZero();
    assertThat(countByHash(expired15Hash)).isZero();
    assertThat(countByHash(revoked13Hash)).isEqualTo(1L);
    assertThat(countByHash(expired1Hash)).isEqualTo(1L);
    assertThat(countByHash(validHash)).isEqualTo(1L);
    assertThat(count("refresh_token", "user_id = :id", user.userId())).isEqualTo(3L);
  }

  /**
   * AT-83: retention purge deletes the entire recognition job prefix {@code recognition/{VX}/{JX}/}
   * (including leftover failed attempt 1 objects and succeeded attempt 2 files) and removes JX and
   * its outbox rows, while leaving active version VA's recognition files and JA untouched.
   */
  @Test
  void purgeDeletesRecognitionJobPrefix() throws Exception {
    Account leader = auth.newAccount("at83-leader");
    UUID groupId = org.createOrchestra(leader, "AT83-Orch");

    // Draft VX (T-15d) with RECOGNITION job JX succeeding on attempt 2 + leftover attempt 1 object.
    UUID scoreX = scores.createScore(leader, groupId, "AT83-SX");
    UUID scoreXPart1 = scores.createScorePart(leader, scoreX, "P1");
    UUID scoreXPart2 = scores.createScorePart(leader, scoreX, "P2");
    UUID vx = versions.createFirstDraft(leader, scoreX);
    ProcessingJob jx = jobService.submit(JobType.RECOGNITION, vx, null);

    // Attempt 1: STARTED -> retryable FAILED.
    assertThat(
            jobService.onEvent(
                new JobEvent(
                    jx.getId(),
                    JobType.RECOGNITION,
                    vx,
                    1,
                    JobEventType.STARTED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    null,
                    null)))
        .isEqualTo(EventResult.APPLIED);
    assertThat(
            jobService.onEvent(
                new JobEvent(
                    jx.getId(),
                    JobType.RECOGNITION,
                    vx,
                    1,
                    JobEventType.FAILED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    null,
                    new JobError("transient_error", true))))
        .isEqualTo(EventResult.APPLIED);

    // Attempt 2: put 3 files under /2/ and SUCCEED.
    String attempt2Prefix = NotationJsonFixtures.attemptPrefix(vx, jx.getId(), 2);
    Artifact jxNotation =
        NotationJsonFixtures.twoPartStandard(jx.getId(), vx, Ids.next(), scoreXPart1, scoreXPart2);
    NotationJsonFixtures.putAttemptOutputs(storage, attempt2Prefix, jxNotation);
    assertThat(
            jobService.onEvent(
                new JobEvent(
                    jx.getId(),
                    JobType.RECOGNITION,
                    vx,
                    2,
                    JobEventType.SUCCEEDED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    jxNotation.toEventResult(storageProperties.bucket(), attempt2Prefix),
                    null)))
        .isEqualTo(EventResult.APPLIED);

    // Re-seed leftover file under attempt 1 prefix (simulating SG16 best-effort cleanup failure).
    String leftoverAttempt1Key = "recognition/" + vx + "/" + jx.getId() + "/1/x";
    storage.put(leftoverAttempt1Key, "leftover".getBytes(StandardCharsets.UTF_8), "text/plain");
    assertThat(objectStore.listKeys("recognition/" + vx + "/")).hasSize(4);

    versions.discard(leader, vx);
    setVersionStatusChangedAt(vx, NOW.minus(Duration.ofDays(15)));

    // Active version VA with RECOGNITION job JA succeeding on attempt 1 (3 files).
    UUID scoreA = scores.createScore(leader, groupId, "AT83-SA");
    UUID scoreAPart1 = scores.createScorePart(leader, scoreA, "P1");
    UUID scoreAPart2 = scores.createScorePart(leader, scoreA, "P2");
    UUID va = versions.createFirstDraft(leader, scoreA);
    ProcessingJob ja = jobService.submit(JobType.RECOGNITION, va, null);
    String jaPrefix = NotationJsonFixtures.attemptPrefix(va, ja.getId(), 1);
    Artifact jaNotation =
        NotationJsonFixtures.twoPartStandard(ja.getId(), va, Ids.next(), scoreAPart1, scoreAPart2);
    NotationJsonFixtures.putAttemptOutputs(storage, jaPrefix, jaNotation);
    assertThat(
            jobService.onEvent(
                new JobEvent(
                    ja.getId(),
                    JobType.RECOGNITION,
                    va,
                    1,
                    JobEventType.SUCCEEDED,
                    "worker/1.0",
                    NOW,
                    NOW,
                    jaNotation.toEventResult(storageProperties.bucket(), jaPrefix),
                    null)))
        .isEqualTo(EventResult.APPLIED);
    versions.publish(leader, va);

    List<String> vaKeysBefore = objectStore.listKeys("recognition/" + va + "/");
    assertThat(vaKeysBefore).hasSize(3);
    assertThat(count("job_outbox", "job_id = :id", jx.getId())).isGreaterThan(0);

    // Execute retention purge.
    retentionCleanupJob.runOnce();

    assertThat(objectStore.listKeys("recognition/" + vx + "/")).isEmpty();
    assertThat(count("processing_job", "job_id = :id", jx.getId())).isZero();
    assertThat(count("job_outbox", "job_id = :id", jx.getId())).isZero();
    assertThat(count("score_version", "version_id = :id", vx)).isZero();

    // VA's 3 files and JA row remain completely unchanged.
    assertThat(objectStore.listKeys("recognition/" + va + "/"))
        .containsExactlyInAnyOrderElementsOf(vaKeysBefore);
    ProcessingJob jaAfter = jobService.get(ja.getId());
    assertThat(jaAfter.getResultRef()).isEqualTo(jaPrefix);
  }

  /**
   * Verifies two additional Layer 1 / Layer 2 rules from entities.md §2.1: (1) a PDF re-exported
   * via history path on an already-expired retained version stays for 14 days from creation, and
   * (2) a discarded sub-group with a session-referenced version deletes its announcements while
   * keeping its ancestor PartGroup chain.
   */
  @Test
  void historyPathPdfAndDiscardedGroupAncestorsRespectRetentionRules() throws Exception {
    Account conductor = auth.newAccount("extra-conductor");
    Account partLeader = auth.newAccount("extra-part-leader");
    Account member = auth.newAccount("extra-member");

    UUID rootGroup = org.createOrchestra(conductor, "Extra-Root");
    UUID subGroup = org.createSubGroup(conductor, rootGroup, "Extra-Sub", partLeader.userId());
    org.addMember(partLeader, subGroup, member.userId());

    // Announcement on subGroup.
    mvc.perform(
            post("/api/v1/part-groups/" + subGroup + "/announcements")
                .with(bearer(partLeader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(auth.json(Map.of("body", "Notice before discard"))))
        .andExpect(status().isCreated());

    UUID scoreId = scores.createScore(partLeader, subGroup, "Extra-Score");
    UUID partId = scores.createScorePart(partLeader, scoreId, "Oboe");
    UUID v1 = versions.createFirstDraft(partLeader, scoreId);
    recognition.complete(
        v1,
        Spec.of(
            MeasureSpec.of(
                partId,
                "ex-m1",
                "1",
                1,
                ElementSpec.note(
                    "ex-e1", 0.0, 1.0, Map.of("pitch", "A4"), RecognitionStatus.RECOGNIZED))));
    versions.publish(partLeader, v1);

    // Member practices on v1.
    practice.createCompletedSession(
        member, v1, partId, NOW.minus(Duration.ofHours(3)), NOW.minus(Duration.ofHours(2)));

    // Member leaves subGroup so partLeader is sole member and can delete subGroup.
    UUID memberMembershipId = org.membershipId(member, subGroup);
    mvc.perform(
            post("/api/v1/memberships/" + memberMembershipId + "/leave")
                .with(bearer(member.accessToken())))
        .andExpect(status().isOk());
    org.deleteGroup(partLeader, subGroup);

    // Backdate subGroup & v1 to T-20d.
    Instant twentyDaysAgo = NOW.minus(Duration.ofDays(20));
    setGroupStatusChangedAt(subGroup, twentyDaysAgo);
    setVersionStatusChangedAt(v1, twentyDaysAgo);

    // Member requests a fresh PDF via history path at T-10d (< 14d old).
    UUID freshPdfJobId = requestPdfExport(member, v1);
    String freshPdfKey = "exports/" + v1 + "/" + freshPdfJobId + ".pdf";
    jobs.succeedPdf(freshPdfJobId, freshPdfKey);
    setJobTimestamps(freshPdfJobId, NOW.minus(Duration.ofDays(10)));

    retentionCleanupJob.runOnce();

    // Announcement on discarded subGroup is purged (Layer 1).
    assertThat(count("announcement", "group_id = :id", subGroup)).isZero();
    // Version, score, part, subGroup and rootGroup stay (Layer 2: session references v1).
    assertThat(count("score_version", "version_id = :id", v1)).isEqualTo(1L);
    assertThat(count("score", "score_id = :id", scoreId)).isEqualTo(1L);
    assertThat(count("part_group", "group_id = :id", subGroup)).isEqualTo(1L);
    assertThat(count("part_group", "group_id = :id", rootGroup)).isEqualTo(1L);
    // History-path PDF created 10 days ago is still retained.
    assertThat(jobService.get(freshPdfJobId).getResultRef()).isEqualTo(freshPdfKey);
    assertThat(objectStore.head(freshPdfKey)).isPresent();
  }

  /**
   * Fault isolation &amp; FK guard: a throwing {@link PurgeStep} does not stop subsequent steps
   * (such as {@link AccountPurgeStep} deleting expired tokens), and {@link ScorePurgeStep} skips
   * expired versions that still have {@code measure} or {@code processing_job} rows rather than
   * failing with an FK violation.
   */
  @Test
  void failingStepDoesNotStopLaterStepsAndScoreSkipsVersionsWithChildren() throws Exception {
    Account leader = auth.newAccount("fault-leader");
    UUID groupId = org.createOrchestra(leader, "Fault-Orch");
    UUID scoreId = scores.createScore(leader, groupId, "Fault-Score");
    UUID partId = scores.createScorePart(leader, scoreId, "Horn");

    // Expired discarded draft still holding measure and processing_job rows.
    UUID draftWithChildren = versions.createFirstDraft(leader, scoreId);
    recognition.complete(
        draftWithChildren,
        Spec.of(
            MeasureSpec.of(
                partId,
                "fm-1",
                "1",
                1,
                ElementSpec.note(
                    "fe-1", 0.0, 1.0, Map.of("pitch", "G4"), RecognitionStatus.RECOGNIZED))));
    versions.discard(leader, draftWithChildren);
    setVersionStatusChangedAt(draftWithChildren, NOW.minus(Duration.ofDays(15)));

    // Expired refresh token (T-15d) that AccountPurgeStep must still delete after an earlier
    // failure.
    AuthFixtures.Tokens expiredPair = auth.login(leader.email(), leader.password());
    final String expiredHash = AuthFixtures.refreshTokenHash(expiredPair.refreshToken());
    setRefreshTokenExpiresAt(expiredHash, NOW.minus(Duration.ofDays(15)));

    PurgeStep failingNotationStep =
        new PurgeStep() {
          @Override
          public int order() {
            return 200;
          }

          @Override
          public void purge(Instant cutoff) {
            throw new IllegalStateException("simulated step failure");
          }
        };

    // Run without JobsPurgeStep and with failingNotationStep so measure + processing_job remain
    // when ScorePurgeStep runs, followed by AccountPurgeStep.
    RetentionCleanupJob isolatedJob =
        new RetentionCleanupJob(
            List.of(failingNotationStep, scorePurgeStep, accountPurgeStep),
            retentionProperties,
            clock,
            advisoryLock);
    isolatedJob.runOnce();

    // ScorePurgeStep safely skipped the version that still had measure/processing_job children.
    assertThat(count("score_version", "version_id = :id", draftWithChildren)).isEqualTo(1L);
    // Later AccountPurgeStep still ran and purged the expired refresh token.
    assertThat(countByHash(expiredHash)).isZero();

    // Clean up with the full retention job so this test leaves no expired rows behind.
    retentionCleanupJob.runOnce();
    assertThat(count("score_version", "version_id = :id", draftWithChildren)).isZero();
  }

  /**
   * Multi-instance coordination: when another PostgreSQL session holds the retention advisory lock,
   * {@code runOnce()} skips without purging and runs normally once the lock is released.
   */
  @Test
  void skipsRunWhenAdvisoryLockHeldByAnotherConnection() throws Exception {
    Account leader = auth.newAccount("lock-ret-leader");
    AuthFixtures.Tokens expiredPair = auth.login(leader.email(), leader.password());
    final String expiredHash = AuthFixtures.refreshTokenHash(expiredPair.refreshToken());
    setRefreshTokenExpiresAt(expiredHash, NOW.minus(Duration.ofDays(15)));

    try (Connection holder = dataSource.getConnection()) {
      assertThat(advisoryLock(holder, "SELECT pg_try_advisory_lock(?)")).isTrue();
      try {
        retentionCleanupJob.runOnce();
        assertThat(countByHash(expiredHash)).isEqualTo(1L);
      } finally {
        assertThat(advisoryLock(holder, "SELECT pg_advisory_unlock(?)")).isTrue();
      }
    }

    retentionCleanupJob.runOnce();
    assertThat(countByHash(expiredHash)).isZero();
  }

  private static boolean advisoryLock(Connection connection, String sql) throws Exception {
    try (PreparedStatement statement = connection.prepareStatement(sql)) {
      statement.setLong(1, RetentionCleanupJob.ADVISORY_LOCK_KEY);
      try (ResultSet rs = statement.executeQuery()) {
        return rs.next() && rs.getBoolean(1);
      }
    }
  }

  private void assertD13Intact(
      UUID d13,
      String d13FileUri,
      String d13AccompRef,
      long filesBefore,
      long measuresBefore,
      long elementsBefore,
      long annotationsBefore,
      long accompBefore,
      long jobsBefore,
      long outboxBefore,
      List<String> recognitionKeysBefore) {
    assertThat(count("score_version", "version_id = :id", d13)).isEqualTo(1L);
    assertThat(count("score_file", "version_id = :id", d13)).isEqualTo(filesBefore);
    assertThat(count("measure", "version_id = :id", d13)).isEqualTo(measuresBefore);
    assertThat(
            count(
                "music_element",
                "measure_id IN (SELECT measure_id FROM measure WHERE version_id = :id)",
                d13))
        .isEqualTo(elementsBefore);
    assertThat(count("annotation", "version_id = :id", d13)).isEqualTo(annotationsBefore);
    assertThat(count("accompaniment_part", "version_id = :id", d13)).isEqualTo(accompBefore);
    assertThat(count("processing_job", "version_id = :id", d13)).isEqualTo(jobsBefore);
    assertThat(
            count(
                "job_outbox",
                "job_id IN (SELECT job_id FROM processing_job WHERE version_id = :id)",
                d13))
        .isEqualTo(outboxBefore);
    assertThat(objectStore.head(d13FileUri)).isPresent();
    assertThat(objectStore.head(d13AccompRef)).isPresent();
    assertThat(objectStore.listKeys("recognition/" + d13 + "/"))
        .containsExactlyInAnyOrderElementsOf(recognitionKeysBefore);
  }

  private String uploadAndRegisterPng(Account leader, UUID versionId) throws Exception {
    byte[] pngBytes = new byte[128];
    System.arraycopy(PNG_SIGNATURE, 0, pngBytes, 0, PNG_SIGNATURE.length);
    Arrays.fill(pngBytes, PNG_SIGNATURE.length, pngBytes.length, (byte) 0x42);

    String uploadUrlResponse =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/score-files/upload-urls")
                    .with(bearer(leader.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "[{\"fileType\":\"IMAGE\",\"contentType\":\"image/png\","
                            + "\"byteSize\":"
                            + pngBytes.length
                            + ",\"fileOrder\":0}]"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode issued = objectMapper.readTree(uploadUrlResponse).get(0);
    URI uploadUrl = URI.create(issued.get("uploadUrl").asString());
    String objectKey = issued.get("objectKey").asString();

    HttpResponse<Void> putResponse =
        http.send(
            HttpRequest.newBuilder(uploadUrl)
                .header("Content-Type", "image/png")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(pngBytes))
                .build(),
            HttpResponse.BodyHandlers.discarding());
    assertThat(putResponse.statusCode()).isEqualTo(200);

    mvc.perform(
            post("/api/v1/score-versions/" + versionId + "/score-files")
                .with(bearer(leader.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "[{\"fileType\":\"IMAGE\",\"fileOrder\":0,\"objectKey\":\""
                        + objectKey
                        + "\"}]"))
        .andExpect(status().isCreated());

    List<ScoreFile> files = scoreFiles.findByVersionIdOrderByFileOrderAsc(versionId);
    assertThat(files).hasSize(1);
    return files.get(0).getFileUri();
  }

  /** Inserts a shared annotation directly, because no operation adds one to an unsaved draft. */
  private void createSharedAnnotation(Account author, UUID versionId, UUID measureId) {
    annotations.saveAndFlush(
        new Annotation(
            versionId,
            author.userId(),
            measureId,
            jsonPayloads.write(Map.of("page", 0, "x", 10, "y", 20)),
            AnnotationType.MEMO,
            jsonPayloads.write(Map.of("text", "keep tempo")),
            AnnotationVisibility.SHARED));
  }

  private UUID requestPdfExport(Account caller, UUID versionId) throws Exception {
    String body =
        mvc.perform(
                post("/api/v1/score-versions/" + versionId + "/processing-jobs")
                    .with(bearer(caller.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"jobType\":\"PDF_EXPORT\"}"))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    return UUID.fromString(objectMapper.readTree(body).get("jobId").asString());
  }

  private UUID createCompletedSessionWithRunAndFeedback(
      Account user,
      UUID versionId,
      UUID partId,
      Measure measure,
      MusicElement element,
      int hoursAgo) {
    Instant start = NOW.minus(Duration.ofHours(hoursAgo));
    UUID sessionId = practice.createSession(user, versionId, partId, start);
    practice.createRun(
        user,
        sessionId,
        1,
        start.plus(Duration.ofMinutes(1)),
        start.plus(Duration.ofMinutes(4)),
        List.of(
            PracticeFixtures.feedback(measure.getId(), element.getId(), "PITCH", "WITHIN", 0.95)));
    practice.endSession(user, sessionId, start.plus(Duration.ofMinutes(5)));
    return sessionId;
  }

  private void setVersionStatusChangedAt(UUID versionId, Instant at) {
    jdbc.update(
        "UPDATE score_version SET status_changed_at = :at WHERE version_id = :id",
        new MapSqlParameterSource()
            .addValue("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
            .addValue("id", versionId));
  }

  private void setGroupStatusChangedAt(UUID groupId, Instant at) {
    jdbc.update(
        "UPDATE part_group SET status_changed_at = :at WHERE group_id = :id",
        new MapSqlParameterSource()
            .addValue("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
            .addValue("id", groupId));
  }

  private void setUserStatusChangedAt(UUID userId, Instant at) {
    jdbc.update(
        "UPDATE users SET status_changed_at = :at WHERE user_id = :id",
        new MapSqlParameterSource()
            .addValue("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
            .addValue("id", userId));
  }

  private void setMembershipStatusChangedAt(UUID membershipId, Instant at) {
    jdbc.update(
        "UPDATE membership SET status_changed_at = :at WHERE membership_id = :id",
        new MapSqlParameterSource()
            .addValue("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
            .addValue("id", membershipId));
  }

  private void logoutRefreshToken(AuthFixtures.Tokens tokens) throws Exception {
    mvc.perform(
            post("/api/v1/auth/logout")
                .with(bearer(tokens.accessToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(auth.json(Map.of("refreshToken", tokens.refreshToken()))))
        .andExpect(status().isNoContent());
  }

  private void setRefreshTokenRevokedAt(String tokenHash, Instant at) {
    jdbc.update(
        "UPDATE refresh_token SET revoked_at = :at WHERE token_hash = :hash",
        new MapSqlParameterSource()
            .addValue("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
            .addValue("hash", tokenHash));
  }

  private void setRefreshTokenExpiresAt(String tokenHash, Instant at) {
    jdbc.update(
        "UPDATE refresh_token SET expires_at = :at WHERE token_hash = :hash",
        new MapSqlParameterSource()
            .addValue("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
            .addValue("hash", tokenHash));
  }

  private void setJobTimestamps(UUID jobId, Instant at) {
    OffsetDateTime ts = OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
    jdbc.update(
        "UPDATE processing_job SET requested_at = :at,"
            + " started_at = CASE WHEN started_at IS NOT NULL THEN :at ELSE NULL END,"
            + " finished_at = CASE WHEN finished_at IS NOT NULL THEN :at ELSE NULL END"
            + " WHERE job_id = :id",
        new MapSqlParameterSource().addValue("at", ts).addValue("id", jobId));
  }

  private long count(String table, String where, UUID id) {
    Long value =
        jdbc.queryForObject(
            "SELECT count(*) FROM " + table + " WHERE " + where,
            new MapSqlParameterSource("id", id),
            Long.class);
    return value == null ? 0L : value;
  }

  private long count(String table, String where, UUID s1, UUID s2) {
    Long value =
        jdbc.queryForObject(
            "SELECT count(*) FROM " + table + " WHERE " + where,
            new MapSqlParameterSource().addValue("s1", s1).addValue("s2", s2),
            Long.class);
    return value == null ? 0L : value;
  }

  private long countByHash(String tokenHash) {
    Long value =
        jdbc.queryForObject(
            "SELECT count(*) FROM refresh_token WHERE token_hash = :hash",
            new MapSqlParameterSource("hash", tokenHash),
            Long.class);
    return value == null ? 0L : value;
  }

  private long countByIds(String table, String idColumn, List<UUID> ids) {
    Long value =
        jdbc.queryForObject(
            "SELECT count(*) FROM " + table + " WHERE " + idColumn + " IN (:ids)",
            new MapSqlParameterSource("ids", ids),
            Long.class);
    return value == null ? 0L : value;
  }
}
