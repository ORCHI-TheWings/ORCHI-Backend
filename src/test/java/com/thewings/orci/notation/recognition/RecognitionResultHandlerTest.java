package com.thewings.orci.notation.recognition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.storage.ObjectStore;
import com.thewings.orci.common.storage.ObjectTooLargeException;
import com.thewings.orci.common.storage.StorageException;
import com.thewings.orci.jobs.JobOutcome;
import com.thewings.orci.jobs.JobStatus;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.JobView;
import com.thewings.orci.jobs.ResultInvalidException;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElement;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.score.ScorePart;
import com.thewings.orci.score.ScorePartRepository;
import com.thewings.orci.score.ScoreVersion;
import com.thewings.orci.score.ScoreVersionRepository;
import com.thewings.orci.support.NotationJsonFixtures;
import com.thewings.orci.support.NotationJsonFixtures.Artifact;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Unit tests for {@link RecognitionResultProperties} and {@link RecognitionResultHandler} edge
 * cases.
 */
class RecognitionResultHandlerTest {

  private static final Instant NOW = Instant.parse("2026-11-05T09:00:00Z");

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner().withUserConfiguration(RecognitionResultConfig.class);

  private ObjectStore objectStore;
  private ObjectMapper objectMapper;
  private ScoreVersionRepository scoreVersions;
  private ScorePartRepository scoreParts;
  private MeasureRepository measures;
  private MusicElementRepository elements;
  private DataSource dataSource;
  private Connection connection;
  private PreparedStatement preparedStatement;
  private ResultSet resultSet;
  private Savepoint savepoint;
  private RecognitionResultHandler handler;

  @BeforeEach
  void setUp() throws Exception {
    objectStore = mock(ObjectStore.class);
    objectMapper = new ObjectMapper();
    scoreVersions = mock(ScoreVersionRepository.class);
    scoreParts = mock(ScorePartRepository.class);
    measures = mock(MeasureRepository.class);
    elements = mock(MusicElementRepository.class);
    dataSource = mock(DataSource.class);
    connection = mock(Connection.class);
    preparedStatement = mock(PreparedStatement.class);
    resultSet = mock(ResultSet.class);
    savepoint = mock(Savepoint.class);
    when(dataSource.getConnection()).thenReturn(connection);
    when(connection.getAutoCommit()).thenReturn(false);
    when(connection.setSavepoint()).thenReturn(savepoint);
    when(connection.prepareStatement(anyString())).thenReturn(preparedStatement);
    when(preparedStatement.executeQuery()).thenReturn(resultSet);
    when(resultSet.next()).thenReturn(true);
    when(resultSet.getBoolean(1)).thenReturn(true);
    when(scoreVersions.findById(any()))
        .thenAnswer(invocation -> Optional.of(draftVersion(Ids.next())));
    handler =
        new RecognitionResultHandler(
            objectStore,
            objectMapper,
            scoreVersions,
            scoreParts,
            measures,
            elements,
            dataSource,
            new RecognitionResultProperties(DataSize.ofMegabytes(10)),
            "orci");
  }

  @Test
  void bindsDefaultAndOverriddenNotationMaxBytes() {
    contextRunner.run(
        context -> {
          RecognitionResultProperties defaults = context.getBean(RecognitionResultProperties.class);
          assertThat(defaults.notationMaxBytes()).isEqualTo(DataSize.ofMegabytes(10));
          assertThat(defaults.maxBytes()).isEqualTo(10L * 1024L * 1024L);
          assertThat(defaults.isNotationMaxBytesPositive()).isTrue();
        });

    contextRunner
        .withPropertyValues("orci.ai.notation-max-bytes=1MB")
        .run(
            context -> {
              RecognitionResultProperties custom =
                  context.getBean(RecognitionResultProperties.class);
              assertThat(custom.notationMaxBytes()).isEqualTo(DataSize.ofMegabytes(1));
              assertThat(custom.maxBytes()).isEqualTo(1024L * 1024L);
            });

    assertThat(new RecognitionResultProperties(DataSize.ofBytes(0)).isNotationMaxBytesPositive())
        .isFalse();
  }

  @Test
  void rejectsObjectTooLargeEvenWhenEventUnderReportsByteSize() {
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    JobView job = runningJob(jobId, versionId, 1);
    String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact notation = NotationJsonFixtures.twoPartStandard(jobId, versionId, fileId);
    Map<String, Object> result = notation.toEventResult("orci", prefix);

    when(objectStore.read(eq(prefix + "notation.json"), anyLong()))
        .thenThrow(new ObjectTooLargeException(prefix + "notation.json", 10L * 1024L * 1024L));

    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", result)))
        .isInstanceOf(ResultInvalidException.class)
        .hasCauseInstanceOf(ObjectTooLargeException.class);
    verifyNoInteractions(measures, elements);
  }

  @Test
  void rejectsInvalidSchemaVersionVersionIdElementUsrKeyAndWorkerStatuses() {
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    JobView job = runningJob(jobId, versionId, 1);
    String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base = NotationJsonFixtures.twoPartStandard(jobId, versionId, fileId);

    // 1. Wrong schemaVersion
    ObjectNode wrongSchema = NotationJsonFixtures.parseObject(base.bytes());
    wrongSchema.put("schemaVersion", 1);
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(wrongSchema, base.summary()));

    // 2. Wrong versionId
    ObjectNode wrongVersion = NotationJsonFixtures.parseObject(base.bytes());
    wrongVersion.put("versionId", Ids.next().toString());
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(wrongVersion, base.summary()));

    // 3. Element stableKey starts with usr-
    ObjectNode usrElement = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) usrElement.get("parts").get(0).get("measures").get(0).get("elements").get(0))
        .put("stableKey", "usr-123");
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(usrElement, base.summary()));

    // 4. Worker emits CORRECTED recognitionStatus (backend-only)
    ObjectNode correctedStatus = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) correctedStatus.get("parts").get(0).get("measures").get(0).get("elements").get(0))
        .put("recognitionStatus", "CORRECTED");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(correctedStatus, base.summary()));

    // 5. Key outside attempt prefix
    Map<String, Object> badKeyResult = base.toEventResult("orci", prefix);
    @SuppressWarnings("unchecked")
    Map<String, Object> notationRef = (Map<String, Object>) badKeyResult.get("notation");
    notationRef.put("key", "recognition/other/notation.json");
    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", badKeyResult)))
        .isInstanceOf(ResultInvalidException.class);
  }

  @Test
  void rejectsInvalidPagesCoordinatesOrderingScaleAndBucket() {
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    JobView job = runningJob(jobId, versionId, 1);
    String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base = NotationJsonFixtures.twoPartStandard(jobId, versionId, fileId);

    // 1a. Empty pages[]
    ObjectNode emptyPages = NotationJsonFixtures.parseObject(base.bytes());
    emptyPages.putArray("pages");
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(emptyPages, base.summary()));

    // 1b. Negative fileOrder in pages[]
    ObjectNode negativeFileOrder = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) negativeFileOrder.get("pages").get(0)).put("fileOrder", -1);
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(negativeFileOrder, base.summary()));

    // 1c. Duplicate fileOrder in pages[]: neither entry has a page, so both are page 0
    ObjectNode duplicatePageOrder = NotationJsonFixtures.parseObject(base.bytes());
    ArrayNode dupPages = (ArrayNode) duplicatePageOrder.get("pages");
    ObjectNode secondPage = dupPages.addObject();
    secondPage.put("fileId", Ids.next().toString());
    secondPage.put("fileOrder", 0);
    secondPage.put("width", 2480);
    secondPage.put("height", 3508);
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(duplicatePageOrder, base.summary()));

    // 1d. Non-positive page width and height
    ObjectNode zeroWidth = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) zeroWidth.get("pages").get(0)).put("width", 0);
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(zeroWidth, base.summary()));

    ObjectNode negativeHeight = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) negativeHeight.get("pages").get(0)).put("height", -10);
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(negativeHeight, base.summary()));

    // 2a. Measure sourcePosition.fileOrder not in pages[]
    ObjectNode unknownMeasurePage = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode)
            unknownMeasurePage.get("parts").get(0).get("measures").get(0).get("sourcePosition"))
        .put("fileOrder", 99);
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(unknownMeasurePage, base.summary()));

    // 2b. Element sourcePosition.fileOrder not in pages[]
    ObjectNode unknownElementPage = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode)
            unknownElementPage
                .get("parts")
                .get(0)
                .get("measures")
                .get(0)
                .get("elements")
                .get(0)
                .get("sourcePosition"))
        .put("fileOrder", 1);
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(unknownElementPage, base.summary()));

    // 2c. Element sourcePosition missing bbox key
    ObjectNode missingBbox = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode)
            missingBbox
                .get("parts")
                .get(0)
                .get("measures")
                .get(0)
                .get("elements")
                .get(0)
                .get("sourcePosition"))
        .remove("bbox");
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(missingBbox, base.summary()));

    // 2d. Negative bbox x / y
    ObjectNode negativeBboxX = NotationJsonFixtures.parseObject(base.bytes());
    ObjectNode badBboxX =
        ((ObjectNode)
                negativeBboxX
                    .get("parts")
                    .get(0)
                    .get("measures")
                    .get(0)
                    .get("elements")
                    .get(0)
                    .get("sourcePosition"))
            .putObject("bbox");
    badBboxX.put("x", -1);
    badBboxX.put("y", 10);
    badBboxX.put("width", 20);
    badBboxX.put("height", 30);
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(negativeBboxX, base.summary()));

    // 2e. Non-positive bbox width / height and non-integer bbox coordinates
    ObjectNode zeroBboxWidth = NotationJsonFixtures.parseObject(base.bytes());
    ObjectNode badBboxW =
        ((ObjectNode)
                zeroBboxWidth.get("parts").get(0).get("measures").get(0).get("sourcePosition"))
            .putObject("bbox");
    badBboxW.put("x", 0);
    badBboxW.put("y", 0);
    badBboxW.put("width", 0);
    badBboxW.put("height", 30);
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(zeroBboxWidth, base.summary()));

    ObjectNode floatBboxY = NotationJsonFixtures.parseObject(base.bytes());
    ObjectNode badBboxY =
        ((ObjectNode)
                floatBboxY
                    .get("parts")
                    .get(0)
                    .get("measures")
                    .get(0)
                    .get("elements")
                    .get(0)
                    .get("sourcePosition"))
            .putObject("bbox");
    badBboxY.put("x", 10);
    badBboxY.put("y", 10.5);
    badBboxY.put("width", 20);
    badBboxY.put("height", 30);
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(floatBboxY, base.summary()));

    // 3a. Unsorted beatOffset within a measure
    ObjectNode unsortedBeats = NotationJsonFixtures.parseObject(base.bytes());
    ArrayNode m2Elements =
        (ArrayNode) unsortedBeats.get("parts").get(0).get("measures").get(1).get("elements");
    ((ObjectNode) m2Elements.get(0)).put("beatOffset", 2.0);
    ((ObjectNode) m2Elements.get(1)).put("beatOffset", 1.0);
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(unsortedBeats, base.summary()));

    // 3b. beatOffset with more than 6 decimal places
    ObjectNode tooManyDecimals = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) tooManyDecimals.get("parts").get(0).get("measures").get(0).get("elements").get(0))
        .put("beatOffset", new BigDecimal("0.1234567"));
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(tooManyDecimals, base.summary()));

    // 4a. Wrong bucket in event result.notation.bucket
    Map<String, Object> wrongBucketResult = base.toEventResult("other-bucket", prefix);
    assertThatThrownBy(
            () -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", wrongBucketResult)))
        .isInstanceOf(ResultInvalidException.class);

    // 4b. Missing bucket in event result.notation
    Map<String, Object> missingBucketResult = base.toEventResult("orci", prefix);
    @SuppressWarnings("unchecked")
    Map<String, Object> missingBucketRef =
        (Map<String, Object>) missingBucketResult.get("notation");
    missingBucketRef.remove("bucket");
    assertThatThrownBy(
            () -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", missingBucketResult)))
        .isInstanceOf(ResultInvalidException.class);
    verifyNoInteractions(measures, elements);
  }

  @Test
  void acceptsValidBboxAndSixDecimalBeatOffsetInAscendingOrder() {
    final UUID scoreId = Ids.next();
    ScorePart part1 = new ScorePart(scoreId, null, "Part 1");
    ScorePart part2 = new ScorePart(scoreId, null, "Part 2");
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    final JobView job = runningJob(jobId, versionId, 1);
    final String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base =
        NotationJsonFixtures.twoPartStandard(
            jobId, versionId, fileId, part1.getId(), part2.getId());

    ObjectNode valid = NotationJsonFixtures.parseObject(base.bytes());
    ObjectNode firstMeasure = (ObjectNode) valid.get("parts").get(0).get("measures").get(0);
    ObjectNode measureBbox = ((ObjectNode) firstMeasure.get("sourcePosition")).putObject("bbox");
    measureBbox.put("x", 0);
    measureBbox.put("y", 0);
    measureBbox.put("width", 520);
    measureBbox.put("height", 180);

    ObjectNode firstElem = (ObjectNode) firstMeasure.get("elements").get(0);
    firstElem.put("beatOffset", new BigDecimal("0.333333"));
    ObjectNode elemBbox = ((ObjectNode) firstElem.get("sourcePosition")).putObject("bbox");
    elemBbox.put("x", 12);
    elemBbox.put("y", 24);
    elemBbox.put("width", 20);
    elemBbox.put("height", 60);
    ((ObjectNode) firstMeasure.get("elements").get(1))
        .put("beatOffset", new BigDecimal("0.333333"));

    Artifact artifact = NotationJsonFixtures.fromNode(valid, base.summary());
    when(objectStore.read(eq(prefix + "notation.json"), anyLong())).thenReturn(artifact.bytes());
    when(scoreVersions.findById(versionId)).thenReturn(Optional.of(draftVersion(scoreId)));
    when(scoreParts.findByScoreIdOrderByIdAsc(scoreId)).thenReturn(List.of(part1, part2));

    handler.apply(
        job, new JobOutcome(prefix, "worker/1.0", artifact.toEventResult("orci", prefix)));

    // The measure position is stored as received, with page 0 added because the result has none.
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<Measure>> savedMeasures = ArgumentCaptor.forClass(List.class);
    verify(measures).saveAllAndFlush(savedMeasures.capture());
    assertThat(objectMapper.readTree(savedMeasures.getValue().get(0).getSourcePosition()))
        .isEqualTo(
            objectMapper.readTree(
                "{\"fileOrder\":0,\"page\":0,"
                    + "\"bbox\":{\"x\":0,\"y\":0,\"width\":520,\"height\":180}}"));
    assertThat(objectMapper.readTree(savedMeasures.getValue().get(1).getSourcePosition()))
        .isEqualTo(objectMapper.readTree("{\"fileOrder\":0,\"page\":0,\"bbox\":null}"));
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<MusicElement>> savedElements = ArgumentCaptor.forClass(List.class);
    verify(elements).saveAllAndFlush(savedElements.capture());
    assertThat(objectMapper.readTree(savedElements.getValue().get(0).getSourcePosition()))
        .isEqualTo(
            objectMapper.readTree(
                "{\"fileOrder\":0,\"page\":0,"
                    + "\"bbox\":{\"x\":12,\"y\":24,\"width\":20,\"height\":60}}"));
  }

  @Test
  void matchesPositionsToPagesByFileOrderAndPage() {
    final UUID scoreId = Ids.next();
    ScorePart part1 = new ScorePart(scoreId, null, "Part 1");
    ScorePart part2 = new ScorePart(scoreId, null, "Part 2");
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    final JobView job = runningJob(jobId, versionId, 1);
    final String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base =
        NotationJsonFixtures.twoPartStandard(
            jobId, versionId, fileId, part1.getId(), part2.getId());
    when(scoreVersions.findById(versionId)).thenReturn(Optional.of(draftVersion(scoreId)));
    when(scoreParts.findByScoreIdOrderByIdAsc(scoreId)).thenReturn(List.of(part1, part2));

    // 1. A position on a page that pages[] does not list: fileOrder 0 has page 0 only.
    ObjectNode unknownPage = NotationJsonFixtures.parseObject(base.bytes());
    firstMeasurePosition(unknownPage).put("page", 1);
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(unknownPage, base.summary()));

    // 2. page that is not an integer >= 0, in a position and in pages[].
    ObjectNode negativePage = NotationJsonFixtures.parseObject(base.bytes());
    firstMeasurePosition(negativePage).put("page", -1);
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(negativePage, base.summary()));

    ObjectNode textPage = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) textPage.get("pages").get(0)).put("page", "0");
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(textPage, base.summary()));

    // 3. Two pages[] entries with the same fileOrder and page.
    ObjectNode duplicatePage = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) duplicatePage.get("pages").get(0)).put("page", 1);
    addPage(duplicatePage, 0, 1);
    firstMeasurePosition(duplicatePage).put("page", 1);
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(duplicatePage, base.summary()));

    // 4. One file with two pages is accepted: the same fileOrder and different page. Top-level
    // fields the handler does not read, such as the worker's dynamicSpans, do not fail the result.
    ObjectNode twoPages = NotationJsonFixtures.parseObject(base.bytes());
    addPage(twoPages, 0, 1);
    firstMeasurePosition(twoPages).put("page", 1);
    twoPages.putArray("dynamicSpans").addObject().put("kind", "diminuendo");
    Artifact artifact = NotationJsonFixtures.fromNode(twoPages, base.summary());
    when(objectStore.read(eq(prefix + "notation.json"), anyLong())).thenReturn(artifact.bytes());

    handler.apply(
        job, new JobOutcome(prefix, "worker/1.0", artifact.toEventResult("orci", prefix)));

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<Measure>> savedMeasures = ArgumentCaptor.forClass(List.class);
    verify(measures).saveAllAndFlush(savedMeasures.capture());
    assertThat(objectMapper.readTree(savedMeasures.getValue().get(0).getSourcePosition()))
        .isEqualTo(objectMapper.readTree("{\"fileOrder\":0,\"page\":1,\"bbox\":null}"));
  }

  @Test
  void rejectsBboxOutsideItsPageAndAcceptsBboxAtThePageEdge() {
    final UUID scoreId = Ids.next();
    ScorePart part1 = new ScorePart(scoreId, null, "Part 1");
    ScorePart part2 = new ScorePart(scoreId, null, "Part 2");
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    final JobView job = runningJob(jobId, versionId, 1);
    final String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base =
        NotationJsonFixtures.twoPartStandard(
            jobId, versionId, Ids.next(), part1.getId(), part2.getId());
    when(scoreVersions.findById(versionId)).thenReturn(Optional.of(draftVersion(scoreId)));
    when(scoreParts.findByScoreIdOrderByIdAsc(scoreId)).thenReturn(List.of(part1, part2));

    // Page 0 is 2480x3508 and page 1 is 1000x800, so each box must be compared with its own page.
    ObjectNode twoPages = NotationJsonFixtures.parseObject(base.bytes());
    addPage(twoPages, 0, 1);
    ((ObjectNode) twoPages.get("pages").get(1)).put("width", 1000).put("height", 800);

    // One pixel past the right or bottom edge, and sums that overflow an int.
    int[][] outside = {
      {900, 700, 101, 100},
      {900, 700, 100, 101},
      {Integer.MAX_VALUE, 0, Integer.MAX_VALUE, 1},
      {0, Integer.MAX_VALUE, 1, Integer.MAX_VALUE}
    };
    for (int[] box : outside) {
      ObjectNode badMeasure = twoPages.deepCopy();
      putBbox(firstMeasurePosition(badMeasure), 1, box);
      assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(badMeasure, base.summary()));

      ObjectNode badElement = twoPages.deepCopy();
      putBbox(firstElementPosition(badElement), 1, box);
      assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(badElement, base.summary()));
    }

    // Boxes that end exactly at the page edge are accepted.
    putBbox(firstMeasurePosition(twoPages), 1, 900, 700, 100, 100);
    putBbox(firstElementPosition(twoPages), 0, 0, 0, 2480, 3508);
    Artifact artifact = NotationJsonFixtures.fromNode(twoPages, base.summary());
    when(objectStore.read(eq(prefix + "notation.json"), anyLong())).thenReturn(artifact.bytes());

    handler.apply(
        job, new JobOutcome(prefix, "worker/1.0", artifact.toEventResult("orci", prefix)));

    verify(measures).saveAllAndFlush(org.mockito.ArgumentMatchers.anyList());
    verify(elements).saveAllAndFlush(org.mockito.ArgumentMatchers.anyList());
  }

  private static ObjectNode firstElementPosition(ObjectNode root) {
    return (ObjectNode)
        root.get("parts")
            .get(0)
            .get("measures")
            .get(0)
            .get("elements")
            .get(0)
            .get("sourcePosition");
  }

  private static void putBbox(ObjectNode position, int page, int... box) {
    position.put("page", page);
    position
        .putObject("bbox")
        .put("x", box[0])
        .put("y", box[1])
        .put("width", box[2])
        .put("height", box[3]);
  }

  private static ObjectNode firstMeasurePosition(ObjectNode root) {
    return (ObjectNode) root.get("parts").get(0).get("measures").get(0).get("sourcePosition");
  }

  private static void addPage(ObjectNode root, int fileOrder, int page) {
    ObjectNode added = ((ArrayNode) root.get("pages")).addObject();
    added.put("fileId", Ids.next().toString());
    added.put("fileOrder", fileOrder);
    added.put("page", page);
    added.put("width", 2480);
    added.put("height", 3508);
  }

  @Test
  void rejectsNulSurrogatesOverlongStableKeyAndUnsafeJsonbValues() {
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    JobView job = runningJob(jobId, versionId, 1);
    String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base = NotationJsonFixtures.twoPartStandard(jobId, versionId, fileId);

    // 1. NUL in measure stableKey
    ObjectNode nulMeasureKey = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) nulMeasureKey.get("parts").get(0).get("measures").get(0))
        .put("stableKey", "m-0-1\u0000");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(nulMeasureKey, base.summary()));

    // 2. NUL in element stableKey
    ObjectNode nulElementKey = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) nulElementKey.get("parts").get(0).get("measures").get(0).get("elements").get(0))
        .put("stableKey", "e-0-1-1\u0000");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(nulElementKey, base.summary()));

    // 3. NUL in displayNumber
    ObjectNode nulDisplayNumber = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) nulDisplayNumber.get("parts").get(0).get("measures").get(0))
        .put("displayNumber", "1\u0000a");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(nulDisplayNumber, base.summary()));

    // 4. NUL in nested valuePayload string value (inside object and array)
    ObjectNode nulPayloadValue = NotationJsonFixtures.parseObject(base.bytes());
    ObjectNode payloadValueTarget =
        (ObjectNode)
            nulPayloadValue
                .get("parts")
                .get(0)
                .get("measures")
                .get(0)
                .get("elements")
                .get(1)
                .get("valuePayload");
    ((ObjectNode) payloadValueTarget.get("pitch")).put("step", "G\u0000");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(nulPayloadValue, base.summary()));

    ObjectNode nulPayloadArray = NotationJsonFixtures.parseObject(base.bytes());
    ObjectNode payloadArrayTarget =
        (ObjectNode)
            nulPayloadArray
                .get("parts")
                .get(0)
                .get("measures")
                .get(0)
                .get("elements")
                .get(0)
                .get("valuePayload");
    payloadArrayTarget.putArray("tags").add("ok").add("bad\u0000tag");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(nulPayloadArray, base.summary()));

    // 5. NUL in nested valuePayload object key
    ObjectNode nulPayloadKey = NotationJsonFixtures.parseObject(base.bytes());
    ObjectNode payloadKeyTarget =
        (ObjectNode)
            nulPayloadKey
                .get("parts")
                .get(0)
                .get("measures")
                .get(0)
                .get("elements")
                .get(0)
                .get("valuePayload");
    payloadKeyTarget.put("k\u0000ey", "value");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(nulPayloadKey, base.summary()));

    // 6. NUL in sourcePosition string value and key
    ObjectNode nulSourcePosition = NotationJsonFixtures.parseObject(base.bytes());
    ObjectNode sourcePosTarget =
        (ObjectNode)
            nulSourcePosition
                .get("parts")
                .get(0)
                .get("measures")
                .get(0)
                .get("elements")
                .get(0)
                .get("sourcePosition");
    sourcePosTarget.put("note", "x\u0000y");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(nulSourcePosition, base.summary()));

    // 7. Unpaired UTF-16 surrogate in displayNumber and valuePayload
    ObjectNode unpairedSurrogate = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) unpairedSurrogate.get("parts").get(0).get("measures").get(0))
        .put("displayNumber", "1\uD800");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(unpairedSurrogate, base.summary()));

    // 8. Overlong stableKey (> 255 UTF-8 bytes)
    ObjectNode overlongStableKey = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) overlongStableKey.get("parts").get(0).get("measures").get(0))
        .put("stableKey", "m-" + "a".repeat(256));
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(overlongStableKey, base.summary()));

    // 9. Excessive nesting depth in valuePayload (> 64)
    ObjectNode deepPayload = NotationJsonFixtures.parseObject(base.bytes());
    ObjectNode cursor =
        (ObjectNode)
            deepPayload
                .get("parts")
                .get(0)
                .get("measures")
                .get(0)
                .get("elements")
                .get(0)
                .get("valuePayload");
    for (int d = 0; d < 70; d++) {
      cursor = cursor.putObject("n");
    }
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(deepPayload, base.summary()));

    // 10. Non-finite/overflowing numeric literal in duration (double precision column)
    ObjectNode hugeDuration = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) hugeDuration.get("parts").get(0).get("measures").get(0).get("elements").get(0))
        .put("duration", new BigDecimal("1e500"));
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(hugeDuration, base.summary()));
  }

  @Test
  void rejectsNullResultRefDuplicateJsonKeysAndDatabaseJsonbRejection() throws Exception {
    final UUID scoreId = Ids.next();
    ScorePart part1 = new ScorePart(scoreId, null, "Part 1");
    ScorePart part2 = new ScorePart(scoreId, null, "Part 2");
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    JobView job = runningJob(jobId, versionId, 1);
    String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base =
        NotationJsonFixtures.twoPartStandard(
            jobId, versionId, fileId, part1.getId(), part2.getId());

    // 1. Null resultRef rejected immediately
    Map<String, Object> validResult = base.toEventResult("orci", prefix);
    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(null, "worker/1.0", validResult)))
        .isInstanceOf(ResultInvalidException.class);
    verifyNoInteractions(measures, elements);

    // 2. Duplicate object keys in notation.json (strict duplicate detection)
    String baseJson = new String(base.bytes(), StandardCharsets.UTF_8);
    String dupKeyJson = baseJson.replace("\"beats\":4", "\"beats\":4,\"beats\":3");
    assertThat(dupKeyJson).isNotEqualTo(baseJson);
    Artifact dupArtifact =
        NotationJsonFixtures.fromBytes(dupKeyJson.getBytes(StandardCharsets.UTF_8), base.summary());
    assertInvalidMutation(job, prefix, dupArtifact);

    // 3. Database rejects serialized jsonb under savepoint -> rolls back savepoint & throws
    // ResultInvalidException
    when(objectStore.read(eq(prefix + "notation.json"), anyLong())).thenReturn(base.bytes());
    when(scoreVersions.findById(versionId)).thenReturn(Optional.of(draftVersion(scoreId)));
    when(scoreParts.findByScoreIdOrderByIdAsc(scoreId)).thenReturn(List.of(part1, part2));
    when(preparedStatement.executeQuery())
        .thenThrow(new SQLException("ERROR: value overflows numeric format", "22003"));

    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", validResult)))
        .isInstanceOf(ResultInvalidException.class)
        .hasCauseInstanceOf(SQLException.class);
    verify(connection).setSavepoint();
    verify(connection).rollback(savepoint);
    verify(connection).releaseSavepoint(savepoint);
    verifyNoInteractions(measures, elements);
  }

  @Test
  void propagatesTransientDbErrorsAndConvertsSqlState22DataExceptions() throws Exception {
    final UUID scoreId = Ids.next();
    ScorePart part1 = new ScorePart(scoreId, null, "Part 1");
    ScorePart part2 = new ScorePart(scoreId, null, "Part 2");
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    final JobView job = runningJob(jobId, versionId, 1);
    final String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base =
        NotationJsonFixtures.twoPartStandard(
            jobId, versionId, fileId, part1.getId(), part2.getId());
    final Map<String, Object> validResult = base.toEventResult("orci", prefix);

    when(objectStore.read(eq(prefix + "notation.json"), anyLong())).thenReturn(base.bytes());
    when(scoreVersions.findById(versionId)).thenReturn(Optional.of(draftVersion(scoreId)));
    when(scoreParts.findByScoreIdOrderByIdAsc(scoreId)).thenReturn(List.of(part1, part2));

    // 1. Transient connection failure -> propagates CannotGetJdbcConnectionException
    doThrow(new SQLException("pool exhausted", "08001")).when(dataSource).getConnection();
    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", validResult)))
        .isInstanceOf(CannotGetJdbcConnectionException.class);
    doReturn(connection).when(dataSource).getConnection();

    // 2. Transient query timeout (SQLState 57014) -> propagates DataAccessException (NOT
    // ResultInvalidException)
    doThrow(new SQLException("canceling statement due to statement timeout", "57014"))
        .when(preparedStatement)
        .executeQuery();
    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", validResult)))
        .isInstanceOf(DataAccessException.class)
        .isNotInstanceOf(ResultInvalidException.class);

    // 3. Non-22 SQLState (08006 connection error) -> propagates DataAccessException
    doThrow(new SQLException("connection reset", "08006")).when(preparedStatement).executeQuery();
    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", validResult)))
        .isInstanceOf(DataAccessException.class)
        .isNotInstanceOf(ResultInvalidException.class);

    // 4. SQLState 22003 (numeric value out of range) -> ResultInvalidException
    SQLException numericOverflow = new SQLException("value overflows numeric", "22003");
    doThrow(numericOverflow).when(preparedStatement).executeQuery();
    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", validResult)))
        .isInstanceOf(ResultInvalidException.class)
        .hasCause(numericOverflow);

    // 5. SQLState 22P02 (invalid text representation) -> ResultInvalidException
    SQLException invalidJsonb = new SQLException("invalid input syntax", "22P02");
    doThrow(invalidJsonb).when(preparedStatement).executeQuery();
    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", validResult)))
        .isInstanceOf(ResultInvalidException.class)
        .hasCause(invalidJsonb);

    // 6. SQLState 22003 where savepoint rollback itself fails -> propagates DataAccessException
    doThrow(new SQLException("value overflows numeric", "22003"))
        .when(preparedStatement)
        .executeQuery();
    doThrow(new SQLException("connection dead during rollback", "08006"))
        .when(connection)
        .rollback(savepoint);
    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", validResult)))
        .isInstanceOf(DataAccessException.class)
        .isNotInstanceOf(ResultInvalidException.class);

    verifyNoInteractions(measures, elements);
  }

  @Test
  void reusesTransactionBoundConnectionWithoutAcquiringSecondConnection() throws Exception {
    final UUID scoreId = Ids.next();
    ScorePart part1 = new ScorePart(scoreId, null, "Part 1");
    ScorePart part2 = new ScorePart(scoreId, null, "Part 2");
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    final JobView job = runningJob(jobId, versionId, 1);
    String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base =
        NotationJsonFixtures.twoPartStandard(
            jobId, versionId, fileId, part1.getId(), part2.getId());
    final Map<String, Object> validResult = base.toEventResult("orci", prefix);

    when(objectStore.read(eq(prefix + "notation.json"), anyLong())).thenReturn(base.bytes());
    when(scoreVersions.findById(versionId)).thenReturn(Optional.of(draftVersion(scoreId)));
    when(scoreParts.findByScoreIdOrderByIdAsc(scoreId)).thenReturn(List.of(part1, part2));

    DataSource strictBoundDataSource = mock(DataSource.class);
    RecognitionResultHandler boundHandler =
        new RecognitionResultHandler(
            objectStore,
            objectMapper,
            scoreVersions,
            scoreParts,
            measures,
            elements,
            strictBoundDataSource,
            new RecognitionResultProperties(DataSize.ofMegabytes(10)),
            "orci");

    TransactionSynchronizationManager.bindResource(
        strictBoundDataSource, new ConnectionHolder(connection));
    try {
      boundHandler.apply(job, new JobOutcome(prefix, "worker/1.0", validResult));
    } finally {
      TransactionSynchronizationManager.unbindResource(strictBoundDataSource);
    }

    // Must never call dataSource.getConnection() or close the outer transaction's connection.
    verifyNoInteractions(strictBoundDataSource);
    verify(connection).setSavepoint();
    verify(connection).releaseSavepoint(savepoint);
    verify(connection, never()).close();
    verify(measures).saveAllAndFlush(any());
    verify(elements).saveAllAndFlush(any());
  }

  @Test
  void requiresPagesFileIdAndFormatsSummaryMismatchMessage() {
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    JobView job = runningJob(jobId, versionId, 1);
    String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base = NotationJsonFixtures.twoPartStandard(jobId, versionId, fileId);

    // 1. Missing pages[].fileId -> ResultInvalidException
    ObjectNode missingFileId = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) missingFileId.get("pages").get(0)).remove("fileId");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(missingFileId, base.summary()));

    // 2. Non-UUID pages[].fileId -> ResultInvalidException
    ObjectNode badFileId = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) badFileId.get("pages").get(0)).put("fileId", "not-a-uuid");
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(badFileId, base.summary()));

    // 3. Summary mismatch message formats all 8 counts (no leftover %d)
    when(objectStore.read(eq(prefix + "notation.json"), anyLong())).thenReturn(base.bytes());
    Map<String, Object> mismatchedSummary = base.toEventResult("orci", prefix);
    @SuppressWarnings("unchecked")
    Map<String, Object> summaryMap = (Map<String, Object>) mismatchedSummary.get("summary");
    summaryMap.put("elementCount", 99);
    assertThatThrownBy(
            () -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", mismatchedSummary)))
        .isInstanceOf(ResultInvalidException.class)
        .hasMessageContaining("expected (parts=2, measures=6, elements=99, uncertain=1)")
        .hasMessageContaining("actual (parts=2, measures=6, elements=10, uncertain=1)")
        .hasMessageNotContaining("%d");
    verifyNoInteractions(measures, elements);
  }

  @Test
  void rejectsResultForClosedVersion() {
    UUID scoreId = Ids.next();
    when(scoreParts.findByScoreIdOrderByIdAsc(scoreId))
        .thenReturn(
            List.of(
                new ScorePart(scoreId, null, "Part 1"), new ScorePart(scoreId, null, "Part 2")));

    ScoreVersion discarded = draftVersion(scoreId);
    discarded.discard(NOW);
    UUID discardedVersionId = discarded.getId();
    UUID discardedJobId = Ids.next();
    String discardedPrefix =
        NotationJsonFixtures.attemptPrefix(discardedVersionId, discardedJobId, 1);
    Artifact discardedNotation =
        NotationJsonFixtures.twoPartStandard(discardedJobId, discardedVersionId, Ids.next());
    when(scoreVersions.findById(discardedVersionId)).thenReturn(Optional.of(discarded));
    when(objectStore.read(eq(discardedPrefix + "notation.json"), anyLong()))
        .thenReturn(discardedNotation.bytes());
    JobView discardedJob = runningJob(discardedJobId, discardedVersionId, 1);
    JobOutcome discardedOutcome =
        new JobOutcome(
            discardedPrefix,
            "worker/1.0",
            discardedNotation.toEventResult("orci", discardedPrefix));

    assertThatThrownBy(() -> handler.apply(discardedJob, discardedOutcome))
        .isInstanceOf(ResultInvalidException.class)
        .hasMessageContaining("DISCARDED");

    ScoreVersion superseded = draftVersion(scoreId);
    superseded.publish(Ids.next(), NOW);
    superseded.supersede(NOW);
    UUID supersededVersionId = superseded.getId();
    UUID supersededJobId = Ids.next();
    String supersededPrefix =
        NotationJsonFixtures.attemptPrefix(supersededVersionId, supersededJobId, 1);
    Artifact supersededNotation =
        NotationJsonFixtures.twoPartStandard(supersededJobId, supersededVersionId, Ids.next());
    when(scoreVersions.findById(supersededVersionId)).thenReturn(Optional.of(superseded));
    when(objectStore.read(eq(supersededPrefix + "notation.json"), anyLong()))
        .thenReturn(supersededNotation.bytes());
    JobView supersededJob = runningJob(supersededJobId, supersededVersionId, 1);
    JobOutcome supersededOutcome =
        new JobOutcome(
            supersededPrefix,
            "worker/1.0",
            supersededNotation.toEventResult("orci", supersededPrefix));

    assertThatThrownBy(() -> handler.apply(supersededJob, supersededOutcome))
        .isInstanceOf(ResultInvalidException.class)
        .hasMessageContaining("SUPERSEDED");

    verifyNoInteractions(objectStore, measures, elements);
  }

  @Test
  void validatesScorePartIdAndPartIndexInParts() {
    UUID scoreId = Ids.next();
    ScorePart part1 = new ScorePart(scoreId, null, "Flute");
    ScorePart part2 = new ScorePart(scoreId, null, "Violin");
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    UUID fileId = Ids.next();
    final JobView job = runningJob(jobId, versionId, 1);
    final String prefix = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    Artifact base =
        NotationJsonFixtures.twoPartStandard(
            jobId, versionId, fileId, part1.getId(), part2.getId());
    when(scoreVersions.findById(versionId)).thenReturn(Optional.of(draftVersion(scoreId)));
    when(scoreParts.findByScoreIdOrderByIdAsc(scoreId)).thenReturn(List.of(part1, part2));

    // 1. Missing scorePartId on second part
    ObjectNode missingPartId = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) missingPartId.get("parts").get(1)).remove("scorePartId");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(missingPartId, base.summary()));

    // 2. Null scorePartId
    ObjectNode nullPartId = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) nullPartId.get("parts").get(0)).putNull("scorePartId");
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(nullPartId, base.summary()));

    // 3. Non-UUID scorePartId
    ObjectNode malformedPartId = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) malformedPartId.get("parts").get(0)).put("scorePartId", "not-a-uuid");
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(malformedPartId, base.summary()));

    // 4. Duplicate scorePartId
    ObjectNode duplicatePartId = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) duplicatePartId.get("parts").get(1)).put("scorePartId", part1.getId().toString());
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(duplicatePartId, base.summary()));

    // 5. Foreign scorePartId not belonging to score
    ObjectNode foreignPartId = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) foreignPartId.get("parts").get(1)).put("scorePartId", Ids.next().toString());
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(foreignPartId, base.summary()));

    // 6. partIndex out of range (negative / >= n) and duplicate partIndex
    ObjectNode negativePartIndex = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) negativePartIndex.get("parts").get(0)).put("partIndex", -1);
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(negativePartIndex, base.summary()));

    ObjectNode highPartIndex = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) highPartIndex.get("parts").get(1)).put("partIndex", 2);
    assertInvalidMutation(
        job, prefix, NotationJsonFixtures.fromNode(highPartIndex, base.summary()));

    ObjectNode dupPartIndex = NotationJsonFixtures.parseObject(base.bytes());
    ((ObjectNode) dupPartIndex.get("parts").get(1)).put("partIndex", 0);
    assertInvalidMutation(job, prefix, NotationJsonFixtures.fromNode(dupPartIndex, base.summary()));

    // 7. Non-sequential distinct partIndex [1, 2, 0] with rotated scorePartIds [part3, part1,
    // part2] is accepted and maps every saved measure by parts[].scorePartId (neither array ordinal
    // nor partIndex position).
    ScorePart part3 = new ScorePart(scoreId, null, "Cello");
    when(scoreParts.findByScoreIdOrderByIdAsc(scoreId)).thenReturn(List.of(part1, part2, part3));
    Artifact rotatedBase =
        NotationJsonFixtures.build(
            jobId, versionId, fileId, List.of(part3.getId(), part1.getId(), part2.getId()));
    ObjectNode rotated = NotationJsonFixtures.parseObject(rotatedBase.bytes());
    ((ObjectNode) rotated.get("parts").get(0)).put("partIndex", 1);
    ((ObjectNode) rotated.get("parts").get(1)).put("partIndex", 2);
    ((ObjectNode) rotated.get("parts").get(2)).put("partIndex", 0);
    Artifact validRotated = NotationJsonFixtures.fromNode(rotated, rotatedBase.summary());
    when(objectStore.read(eq(prefix + "notation.json"), anyLong()))
        .thenReturn(validRotated.bytes());

    handler.apply(
        job, new JobOutcome(prefix, "worker/1.0", validRotated.toEventResult("orci", prefix)));

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<Measure>> measuresCaptor = ArgumentCaptor.forClass(List.class);
    verify(measures).saveAllAndFlush(measuresCaptor.capture());
    verify(elements).saveAllAndFlush(org.mockito.ArgumentMatchers.anyList());
    List<Measure> savedMeasures = measuresCaptor.getValue();
    assertThat(savedMeasures).hasSize(9);
    assertThat(savedMeasures)
        .filteredOn(m -> m.getStableKey().startsWith("m-0-"))
        .hasSize(3)
        .allSatisfy(m -> assertThat(m.getScorePartId()).isEqualTo(part3.getId()));
    assertThat(savedMeasures)
        .filteredOn(m -> m.getStableKey().startsWith("m-1-"))
        .hasSize(3)
        .allSatisfy(m -> assertThat(m.getScorePartId()).isEqualTo(part1.getId()));
    assertThat(savedMeasures)
        .filteredOn(m -> m.getStableKey().startsWith("m-2-"))
        .hasSize(3)
        .allSatisfy(m -> assertThat(m.getScorePartId()).isEqualTo(part2.getId()));
  }

  @Test
  void onFailedDeletesAllAttemptPrefixesBestEffortEvenWhenOneFails() {
    UUID versionId = Ids.next();
    UUID jobId = Ids.next();
    JobView job = runningJob(jobId, versionId, 3);
    String p1 = NotationJsonFixtures.attemptPrefix(versionId, jobId, 1);
    final String p2 = NotationJsonFixtures.attemptPrefix(versionId, jobId, 2);
    final String p3 = NotationJsonFixtures.attemptPrefix(versionId, jobId, 3);

    doThrow(new StorageException("transient s3 error")).when(objectStore).deletePrefix(p1);

    handler.onFailed(job, "pipeline_error");

    verify(objectStore).deletePrefix(p1);
    verify(objectStore).deletePrefix(p2);
    verify(objectStore).deletePrefix(p3);
  }

  private void assertInvalidMutation(JobView job, String prefix, Artifact mutated) {
    when(objectStore.read(eq(prefix + "notation.json"), anyLong())).thenReturn(mutated.bytes());
    Map<String, Object> result = mutated.toEventResult("orci", prefix);
    assertThatThrownBy(() -> handler.apply(job, new JobOutcome(prefix, "worker/1.0", result)))
        .isInstanceOf(ResultInvalidException.class);
    verifyNoInteractions(measures, elements);
  }

  private static ScoreVersion draftVersion(UUID scoreId) {
    return new ScoreVersion(scoreId, null, null, null, NOW);
  }

  private static JobView runningJob(UUID jobId, UUID versionId, int attempt) {
    return new JobView(
        jobId,
        JobType.RECOGNITION,
        versionId,
        JobStatus.RUNNING,
        attempt,
        null,
        NOW,
        NOW,
        null,
        null,
        null,
        "orci-ai-worker/0.2.0 recognition/0.1.0");
  }
}
