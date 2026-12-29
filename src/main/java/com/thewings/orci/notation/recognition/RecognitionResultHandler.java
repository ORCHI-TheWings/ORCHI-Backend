package com.thewings.orci.notation.recognition;

import com.thewings.orci.common.storage.ObjectNotFoundException;
import com.thewings.orci.common.storage.ObjectStore;
import com.thewings.orci.common.storage.ObjectTooLargeException;
import com.thewings.orci.jobs.JobOutcome;
import com.thewings.orci.jobs.JobResultHandler;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.JobView;
import com.thewings.orci.jobs.ResultInvalidException;
import com.thewings.orci.notation.ElementType;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElement;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.notation.RecognitionStatus;
import com.thewings.orci.score.ScorePart;
import com.thewings.orci.score.ScorePartRepository;
import com.thewings.orci.score.ScoreVersion;
import com.thewings.orci.score.ScoreVersionRepository;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.support.SQLExceptionTranslator;
import org.springframework.jdbc.support.SQLStateSQLExceptionTranslator;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Validates and loads {@code RECOGNITION} job results from {@code notation.json} into {@link
 * Measure} and {@link MusicElement} rows (AI integration specification sections 5.5, 6.5 and 6.6;
 * Contracts C8, SG13, SG16, SG18).
 *
 * <p>Intentionally NOT annotated with {@code @Transactional}: this handler runs inside {@link
 * com.thewings.orci.jobs.JobService}'s completion transaction and throws {@link
 * ResultInvalidException} before writing any rows so the caller can commit {@code FAILED} ({@code
 * result_invalid}) in the same transaction.
 */
@Component
public class RecognitionResultHandler implements JobResultHandler {

  private static final Logger LOG = LoggerFactory.getLogger(RecognitionResultHandler.class);

  private static final int EXPECTED_SCHEMA_VERSION = 2;
  private static final int SHA256_HEX_LENGTH = 64;
  private static final int MAX_BEAT_OFFSET_SCALE = 6;
  private static final int MAX_STABLE_KEY_UTF8_BYTES = 255;
  private static final int MAX_JSONB_DEPTH = 64;
  private static final int JSONB_VERIFY_BATCH_SIZE = 100;
  private static final String USER_KEY_PREFIX = "usr-";
  private static final String NOTATION_FILENAME = "notation.json";

  private final ObjectStore objectStore;
  private final ObjectMapper objectMapper;
  private final JsonMapper strictNotationMapper;
  private final ScoreVersionRepository scoreVersions;
  private final ScorePartRepository scoreParts;
  private final MeasureRepository measures;
  private final MusicElementRepository elements;
  private final DataSource dataSource;
  private final SQLExceptionTranslator sqlExceptionTranslator;
  private final RecognitionResultProperties properties;
  private final String storageBucket;

  /** Creates a recognition result handler backed by object storage and notation repositories. */
  public RecognitionResultHandler(
      ObjectStore objectStore,
      ObjectMapper objectMapper,
      ScoreVersionRepository scoreVersions,
      ScorePartRepository scoreParts,
      MeasureRepository measures,
      MusicElementRepository elements,
      DataSource dataSource,
      RecognitionResultProperties properties,
      @Value("${orci.storage.bucket:orchi}") String storageBucket) {
    this.objectStore = Objects.requireNonNull(objectStore, "objectStore");
    this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    this.strictNotationMapper =
        JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();
    this.scoreVersions = Objects.requireNonNull(scoreVersions, "scoreVersions");
    this.scoreParts = Objects.requireNonNull(scoreParts, "scoreParts");
    this.measures = Objects.requireNonNull(measures, "measures");
    this.elements = Objects.requireNonNull(elements, "elements");
    this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    this.sqlExceptionTranslator = new SQLStateSQLExceptionTranslator();
    this.properties = Objects.requireNonNull(properties, "properties");
    if (storageBucket == null || storageBucket.isBlank()) {
      throw new IllegalArgumentException("storageBucket must not be blank");
    }
    this.storageBucket = storageBucket;
  }

  @Override
  public JobType handles() {
    return JobType.RECOGNITION;
  }

  @Override
  public void apply(JobView job, JobOutcome outcome) {
    Objects.requireNonNull(job, "job");
    Objects.requireNonNull(outcome, "outcome");

    ScoreVersion version =
        scoreVersions
            .findById(job.versionId())
            .orElseThrow(
                () -> new ResultInvalidException("ScoreVersion not found: " + job.versionId()));
    if (!version.isDraft() && !version.isActive()) {
      throw new ResultInvalidException(
          "ScoreVersion %s is closed (%s)".formatted(job.versionId(), version.getVersionStatus()));
    }

    if (job.attempt() < 1) {
      throw new ResultInvalidException("Recognition job attempt must be >= 1: " + job.attempt());
    }
    String expectedPrefix = attemptPrefix(job.versionId(), job.jobId(), job.attempt());
    if (!expectedPrefix.equals(outcome.resultRef())) {
      throw new ResultInvalidException(
          "Outcome resultRef '%s' does not match attempt prefix '%s'"
              .formatted(outcome.resultRef(), expectedPrefix));
    }

    EventMetadata metadata = parseEventMetadata(outcome.result(), expectedPrefix);
    byte[] rawBytes = readAndVerifyNotationBytes(metadata.notation());
    ParsedNotation parsed = parseAndValidateNotation(rawBytes, job, metadata.summary());

    UUID scoreId = version.getScoreId();
    List<ScorePart> existingParts = scoreParts.findByScoreIdOrderByIdAsc(scoreId);
    if (existingParts.size() != parsed.parts().size()) {
      throw new ResultInvalidException(
          "Recognized part count %d does not match score part count %d"
              .formatted(parsed.parts().size(), existingParts.size()));
    }
    Set<UUID> existingPartIds = new HashSet<>(existingParts.size());
    for (ScorePart existingPart : existingParts) {
      existingPartIds.add(existingPart.getId());
    }
    for (ParsedPart parsedPart : parsed.parts()) {
      if (!existingPartIds.contains(parsedPart.scorePartId())) {
        throw new ResultInvalidException(
            "Recognized scorePartId %s does not belong to score %s"
                .formatted(parsedPart.scorePartId(), scoreId));
      }
    }

    // Structurally verify every distinct jsonb payload with PostgreSQL on the same transaction's
    // connection under a JDBC savepoint so a DB jsonb rejection never aborts the outer tx or
    // acquires a second pooled connection.
    verifyJsonbValuesOnCurrentConnection(parsed.distinctJsonbValues());

    // All validation passed; persist measures and elements mapped by scorePartId.
    persistNotation(job.versionId(), parsed);

    // Delete failed prior attempt prefixes after transaction commit (SG16).
    List<String> failedPrefixes = new ArrayList<>();
    for (int attempt = 1; attempt < job.attempt(); attempt++) {
      failedPrefixes.add(attemptPrefix(job.versionId(), job.jobId(), attempt));
    }
    scheduleCleanupAfterCommit(failedPrefixes);
  }

  @Override
  public void onFailed(JobView job, String errorCode) {
    Objects.requireNonNull(job, "job");
    List<String> allPrefixes = new ArrayList<>();
    for (int attempt = 1; attempt <= job.attempt(); attempt++) {
      allPrefixes.add(attemptPrefix(job.versionId(), job.jobId(), attempt));
    }
    scheduleCleanupAfterCommit(allPrefixes);
  }

  private EventMetadata parseEventMetadata(Map<String, Object> result, String expectedPrefix) {
    if (result == null || result.isEmpty()) {
      throw new ResultInvalidException("Recognition event result is missing");
    }
    Map<?, ?> notationMap = requireMap(result.get("notation"), "result.notation");
    String bucket = requireNonBlankString(notationMap.get("bucket"), "result.notation.bucket");
    if (!storageBucket.equals(bucket)) {
      throw new ResultInvalidException(
          "result.notation.bucket '%s' does not match configured bucket '%s'"
              .formatted(bucket, storageBucket));
    }
    String key = requireNonBlankString(notationMap.get("key"), "result.notation.key");
    String expectedKey = expectedPrefix + NOTATION_FILENAME;
    if (!expectedKey.equals(key)) {
      throw new ResultInvalidException(
          "result.notation.key '%s' does not match expected '%s'".formatted(key, expectedKey));
    }
    long byteSize = requireNonNegativeLong(notationMap.get("byteSize"), "result.notation.byteSize");
    String sha256 = requireSha256Hex(notationMap.get("sha256"), "result.notation.sha256");

    Map<?, ?> summaryMap = requireMap(result.get("summary"), "result.summary");
    int partCount = requireNonNegativeInt(summaryMap.get("partCount"), "result.summary.partCount");
    int measureCount =
        requireNonNegativeInt(summaryMap.get("measureCount"), "result.summary.measureCount");
    int elementCount =
        requireNonNegativeInt(summaryMap.get("elementCount"), "result.summary.elementCount");
    int uncertainElementCount =
        requireNonNegativeInt(
            summaryMap.get("uncertainElementCount"), "result.summary.uncertainElementCount");

    return new EventMetadata(
        new NotationRef(key, byteSize, sha256),
        new SummaryCounts(partCount, measureCount, elementCount, uncertainElementCount));
  }

  private byte[] readAndVerifyNotationBytes(NotationRef ref) {
    long maxBytes = properties.maxBytes();
    if (ref.byteSize() > maxBytes) {
      throw new ResultInvalidException(
          "Reported notation.json byteSize %d exceeds limit %d"
              .formatted(ref.byteSize(), maxBytes));
    }
    byte[] bytes;
    try {
      bytes = objectStore.read(ref.key(), maxBytes);
    } catch (ObjectNotFoundException exception) {
      throw new ResultInvalidException("notation.json not found: " + ref.key(), exception);
    } catch (ObjectTooLargeException exception) {
      throw new ResultInvalidException(
          "notation.json exceeds maximum allowed size of " + maxBytes + " bytes", exception);
    }

    if ((long) bytes.length != ref.byteSize()) {
      throw new ResultInvalidException(
          "notation.json byteSize mismatch: expected %d, actual %d"
              .formatted(ref.byteSize(), bytes.length));
    }
    String actualSha256 = sha256Hex(bytes);
    if (!actualSha256.equalsIgnoreCase(ref.sha256())) {
      throw new ResultInvalidException(
          "notation.json sha256 mismatch: expected %s, actual %s"
              .formatted(ref.sha256(), actualSha256));
    }
    return bytes;
  }

  private ParsedNotation parseAndValidateNotation(
      byte[] rawBytes, JobView job, SummaryCounts expectedSummary) {
    JsonNode root;
    try {
      root = strictNotationMapper.readTree(rawBytes);
    } catch (JacksonException exception) {
      throw new ResultInvalidException("notation.json is not valid JSON", exception);
    }
    if (root == null || !root.isObject()) {
      throw new ResultInvalidException("notation.json root must be a JSON object");
    }

    int schemaVersion = requireJsonInt(root, "schemaVersion");
    if (schemaVersion != EXPECTED_SCHEMA_VERSION) {
      throw new ResultInvalidException("Unsupported notation schemaVersion: " + schemaVersion);
    }

    UUID fileJobId = requireJsonUuid(root, "jobId");
    if (!fileJobId.equals(job.jobId())) {
      throw new ResultInvalidException(
          "notation.json jobId %s does not match job %s".formatted(fileJobId, job.jobId()));
    }
    UUID fileVersionId = requireJsonUuid(root, "versionId");
    if (!fileVersionId.equals(job.versionId())) {
      throw new ResultInvalidException(
          "notation.json versionId %s does not match job version %s"
              .formatted(fileVersionId, job.versionId()));
    }

    Map<PageRef, PageSize> pageSizes = parseAndValidatePages(root.get("pages"));

    JsonNode partsNode = root.get("parts");
    if (partsNode == null || !partsNode.isArray() || partsNode.isEmpty()) {
      throw new ResultInvalidException("notation.json parts must be a non-empty array");
    }

    List<ParsedPart> parsedParts = new ArrayList<>(partsNode.size());
    Set<Integer> seenPartIndices = new HashSet<>(partsNode.size());
    Set<UUID> seenScorePartIds = new HashSet<>(partsNode.size());
    Set<String> seenElementKeys = new HashSet<>();
    Set<String> distinctJsonbValues = new LinkedHashSet<>();
    int totalMeasures = 0;
    int totalElements = 0;
    int totalUncertainElements = 0;

    for (int partOrdinal = 0; partOrdinal < partsNode.size(); partOrdinal++) {
      JsonNode partNode = partsNode.get(partOrdinal);
      if (partNode == null || !partNode.isObject()) {
        throw new ResultInvalidException(
            "notation.json parts[%d] must be an object".formatted(partOrdinal));
      }
      int partIndex = requireJsonInt(partNode, "partIndex");
      if (partIndex < 0 || partIndex >= partsNode.size()) {
        throw new ResultInvalidException(
            "notation.json parts[%d].partIndex must be in 0..%d but was %d"
                .formatted(partOrdinal, partsNode.size() - 1, partIndex));
      }
      if (!seenPartIndices.add(partIndex)) {
        throw new ResultInvalidException(
            "Duplicate partIndex %d in notation.json parts[]".formatted(partIndex));
      }
      UUID scorePartId = requireJsonUuid(partNode, "scorePartId");
      if (!seenScorePartIds.add(scorePartId)) {
        throw new ResultInvalidException(
            "Duplicate scorePartId %s in notation.json parts[]".formatted(scorePartId));
      }

      JsonNode measuresNode = partNode.get("measures");
      if (measuresNode == null || !measuresNode.isArray()) {
        throw new ResultInvalidException(
            "notation.json parts[%d].measures must be an array".formatted(partOrdinal));
      }

      Set<String> seenMeasureKeys = new HashSet<>();
      List<ParsedMeasure> parsedMeasures = new ArrayList<>(measuresNode.size());

      for (int measureOrdinal = 0; measureOrdinal < measuresNode.size(); measureOrdinal++) {
        JsonNode measureNode = measuresNode.get(measureOrdinal);
        if (measureNode == null || !measureNode.isObject()) {
          throw new ResultInvalidException(
              "notation.json parts[%d].measures[%d] must be an object"
                  .formatted(partOrdinal, measureOrdinal));
        }

        String measureStableKey = requireJsonNonBlankString(measureNode, "stableKey");
        validateStableKeyLength(measureStableKey, "Measure");
        if (measureStableKey.startsWith(USER_KEY_PREFIX)) {
          throw new ResultInvalidException(
              "Measure stableKey must not start with '%s': %s"
                  .formatted(USER_KEY_PREFIX, measureStableKey));
        }
        if (!seenMeasureKeys.add(measureStableKey)) {
          throw new ResultInvalidException(
              "Duplicate measure stableKey '%s' in part %d"
                  .formatted(measureStableKey, partOrdinal));
        }

        final String displayNumber = requireJsonNonBlankString(measureNode, "displayNumber");
        int playOrder = requireJsonInt(measureNode, "playOrder");
        if (playOrder < 1) {
          throw new ResultInvalidException(
              "Measure playOrder must be >= 1 for '%s': %d".formatted(measureStableKey, playOrder));
        }
        JsonNode measureSourcePosition = requireJsonObject(measureNode, "sourcePosition");
        validateSourcePosition(
            measureSourcePosition, pageSizes, "measure '" + measureStableKey + "'");
        validateJsonbSafe(
            measureSourcePosition, "measure '" + measureStableKey + "' sourcePosition");
        String measureSourcePositionJson =
            serializeJsonObject(withPage(measureSourcePosition), "measure sourcePosition");
        distinctJsonbValues.add(measureSourcePositionJson);

        JsonNode elementsNode = measureNode.get("elements");
        if (elementsNode == null || !elementsNode.isArray()) {
          throw new ResultInvalidException(
              "Measure '%s' elements must be an array".formatted(measureStableKey));
        }

        List<ParsedElement> parsedElements = new ArrayList<>(elementsNode.size());
        BigDecimal previousBeatOffset = null;
        for (int elementOrdinal = 0; elementOrdinal < elementsNode.size(); elementOrdinal++) {
          JsonNode elementNode = elementsNode.get(elementOrdinal);
          if (elementNode == null || !elementNode.isObject()) {
            throw new ResultInvalidException(
                "Measure '%s' elements[%d] must be an object"
                    .formatted(measureStableKey, elementOrdinal));
          }

          String elementStableKey = requireJsonNonBlankString(elementNode, "stableKey");
          validateStableKeyLength(elementStableKey, "Element");
          if (elementStableKey.startsWith(USER_KEY_PREFIX)) {
            throw new ResultInvalidException(
                "Element stableKey must not start with '%s': %s"
                    .formatted(USER_KEY_PREFIX, elementStableKey));
          }
          if (!seenElementKeys.add(elementStableKey)) {
            throw new ResultInvalidException(
                "Duplicate element stableKey '%s' in version %s"
                    .formatted(elementStableKey, job.versionId()));
          }

          final ElementType elementType = parseElementType(elementNode);
          BigDecimal beatOffsetDecimal = requireJsonBeatOffset(elementNode);
          if (previousBeatOffset != null && beatOffsetDecimal.compareTo(previousBeatOffset) < 0) {
            throw new ResultInvalidException(
                "Measure '%s' elements must be sorted by beatOffset ascending: %s followed %s"
                    .formatted(measureStableKey, beatOffsetDecimal, previousBeatOffset));
          }
          previousBeatOffset = beatOffsetDecimal;
          final double beatOffset = beatOffsetDecimal.doubleValue();
          final double duration = requireJsonNonNegativeDouble(elementNode, "duration");
          JsonNode valuePayloadNode = requireJsonObject(elementNode, "valuePayload");
          validateJsonbSafe(valuePayloadNode, "element '" + elementStableKey + "' valuePayload");
          JsonNode sourcePositionNode = requireJsonObject(elementNode, "sourcePosition");
          validateSourcePosition(
              sourcePositionNode, pageSizes, "element '" + elementStableKey + "'");
          validateJsonbSafe(
              sourcePositionNode, "element '" + elementStableKey + "' sourcePosition");
          final RecognitionStatus recognitionStatus = parseRecognitionStatus(elementNode);
          validateOptionalConfidence(elementNode);

          String valuePayloadJson = serializeJsonObject(valuePayloadNode, "valuePayload");
          String sourcePositionJson =
              serializeJsonObject(withPage(sourcePositionNode), "sourcePosition");
          distinctJsonbValues.add(valuePayloadJson);
          distinctJsonbValues.add(sourcePositionJson);

          parsedElements.add(
              new ParsedElement(
                  elementStableKey,
                  elementType,
                  beatOffset,
                  duration,
                  valuePayloadJson,
                  sourcePositionJson,
                  recognitionStatus));
          totalElements++;
          if (recognitionStatus == RecognitionStatus.UNCERTAIN) {
            totalUncertainElements++;
          }
        }

        parsedMeasures.add(
            new ParsedMeasure(
                measureStableKey,
                displayNumber,
                playOrder,
                measureSourcePositionJson,
                parsedElements));
        totalMeasures++;
      }

      parsedParts.add(new ParsedPart(partIndex, scorePartId, parsedMeasures));
    }

    if (parsedParts.size() != expectedSummary.partCount()
        || totalMeasures != expectedSummary.measureCount()
        || totalElements != expectedSummary.elementCount()
        || totalUncertainElements != expectedSummary.uncertainElementCount()) {
      throw new ResultInvalidException(
          ("notation.json summary mismatch: expected (parts=%d, measures=%d, elements=%d,"
                  + " uncertain=%d), actual (parts=%d, measures=%d, elements=%d, uncertain=%d)")
              .formatted(
                  expectedSummary.partCount(),
                  expectedSummary.measureCount(),
                  expectedSummary.elementCount(),
                  expectedSummary.uncertainElementCount(),
                  parsedParts.size(),
                  totalMeasures,
                  totalElements,
                  totalUncertainElements));
    }

    return new ParsedNotation(parsedParts, List.copyOf(distinctJsonbValues));
  }

  private void verifyJsonbValuesOnCurrentConnection(List<String> distinctJsonbValues) {
    if (distinctJsonbValues.isEmpty()) {
      return;
    }
    Connection connection = DataSourceUtils.getConnection(dataSource);
    Savepoint savepoint = null;
    String currentSql = null;
    try {
      if (!connection.getAutoCommit()) {
        savepoint = connection.setSavepoint();
      }
      for (int start = 0; start < distinctJsonbValues.size(); start += JSONB_VERIFY_BATCH_SIZE) {
        int end = Math.min(start + JSONB_VERIFY_BATCH_SIZE, distinctJsonbValues.size());
        List<String> batch = distinctJsonbValues.subList(start, end);
        currentSql = buildJsonbVerifySql(batch.size());
        try (PreparedStatement statement = connection.prepareStatement(currentSql)) {
          for (int i = 0; i < batch.size(); i++) {
            statement.setString(i + 1, batch.get(i));
          }
          try (ResultSet resultSet = statement.executeQuery()) {
            if (!resultSet.next() || !resultSet.getBoolean(1)) {
              if (savepoint != null) {
                connection.releaseSavepoint(savepoint);
              }
              throw new ResultInvalidException("Database rejected serialized jsonb payload");
            }
          }
        }
      }
      if (savepoint != null) {
        connection.releaseSavepoint(savepoint);
      }
    } catch (SQLException sqlException) {
      boolean rollbackSucceeded = true;
      if (savepoint != null) {
        try {
          connection.rollback(savepoint);
          connection.releaseSavepoint(savepoint);
        } catch (SQLException rollbackException) {
          rollbackSucceeded = false;
          sqlException.addSuppressed(rollbackException);
        }
      }
      if (rollbackSucceeded && isDatabaseDataRejection(sqlException)) {
        throw new ResultInvalidException(
            "Serialized jsonb payload rejected by database", sqlException);
      }
      throw translateSqlException(currentSql, sqlException);
    } finally {
      DataSourceUtils.releaseConnection(connection, dataSource);
    }
  }

  private DataAccessException translateSqlException(String sql, SQLException exception) {
    DataAccessException translated =
        sqlExceptionTranslator.translate("jsonb verification", sql, exception);
    return translated != null
        ? translated
        : new UncategorizedSQLException("jsonb verification", sql, exception);
  }

  private static boolean isDatabaseDataRejection(SQLException exception) {
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    Throwable current = exception;
    while (current != null && visited.add(current)) {
      if (current instanceof SQLException sqlException) {
        SQLException next = sqlException;
        while (next != null) {
          String sqlState = next.getSQLState();
          if (sqlState != null && (sqlState.startsWith("22") || sqlState.startsWith("23"))) {
            return true;
          }
          next = next.getNextException();
        }
      }
      current = current.getCause();
    }
    return false;
  }

  private static String buildJsonbVerifySql(int count) {
    StringBuilder sql =
        new StringBuilder("SELECT bool_and(CAST(v AS jsonb) IS NOT NULL) FROM (VALUES ");
    for (int i = 0; i < count; i++) {
      if (i > 0) {
        sql.append(", ");
      }
      sql.append("(?)");
    }
    sql.append(") AS t(v)");
    return sql.toString();
  }

  private void persistNotation(UUID versionId, ParsedNotation parsed) {
    List<Measure> measureEntities = new ArrayList<>();
    List<MusicElement> elementEntities = new ArrayList<>();

    for (ParsedPart part : parsed.parts()) {
      UUID scorePartId = part.scorePartId();
      for (ParsedMeasure parsedMeasure : part.measures()) {
        Measure measure =
            new Measure(
                versionId,
                scorePartId,
                parsedMeasure.stableKey(),
                parsedMeasure.displayNumber(),
                parsedMeasure.playOrder(),
                parsedMeasure.sourcePositionJson());
        measureEntities.add(measure);

        for (ParsedElement parsedElement : parsedMeasure.elements()) {
          elementEntities.add(
              new MusicElement(
                  measure.getId(),
                  parsedElement.stableKey(),
                  parsedElement.elementType(),
                  parsedElement.beatOffset(),
                  parsedElement.duration(),
                  parsedElement.valuePayloadJson(),
                  parsedElement.sourcePositionJson(),
                  parsedElement.recognitionStatus()));
        }
      }
    }

    measures.saveAllAndFlush(measureEntities);
    elements.saveAllAndFlush(elementEntities);
  }

  private void scheduleCleanupAfterCommit(List<String> prefixes) {
    if (prefixes.isEmpty()) {
      return;
    }
    List<String> toDelete = List.copyOf(prefixes);
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              deletePrefixesBestEffort(toDelete);
            }
          });
    } else {
      deletePrefixesBestEffort(toDelete);
    }
  }

  private void deletePrefixesBestEffort(List<String> prefixes) {
    for (String prefix : prefixes) {
      try {
        objectStore.deletePrefix(prefix);
      } catch (RuntimeException exception) {
        LOG.warn("Failed to delete recognition attempt prefix {}", prefix, exception);
      }
    }
  }

  private String serializeJsonObject(JsonNode node, String fieldName) {
    try {
      return objectMapper.writeValueAsString(node);
    } catch (JacksonException exception) {
      throw new ResultInvalidException("Failed to serialize " + fieldName, exception);
    }
  }

  private static String attemptPrefix(UUID versionId, UUID jobId, int attempt) {
    return "recognition/" + versionId + "/" + jobId + "/" + attempt + "/";
  }

  private static Map<?, ?> requireMap(Object value, String field) {
    if (value instanceof Map<?, ?> map) {
      return map;
    }
    throw new ResultInvalidException(field + " must be an object");
  }

  private static String requireNonBlankString(Object value, String field) {
    if (value instanceof String text && !text.isBlank()) {
      return text;
    }
    throw new ResultInvalidException(field + " must be a non-blank string");
  }

  private static String requireSha256Hex(Object value, String field) {
    String text = requireNonBlankString(value, field);
    if (text.length() != SHA256_HEX_LENGTH) {
      throw new ResultInvalidException(field + " must be a 64-character hex string");
    }
    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      boolean hex =
          (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F');
      if (!hex) {
        throw new ResultInvalidException(field + " must contain only hexadecimal characters");
      }
    }
    return text;
  }

  private static long requireNonNegativeLong(Object value, String field) {
    long parsed;
    if (value instanceof Integer
        || value instanceof Long
        || value instanceof Short
        || value instanceof Byte) {
      parsed = ((Number) value).longValue();
    } else if (value instanceof BigInteger bigInt) {
      try {
        parsed = bigInt.longValueExact();
      } catch (ArithmeticException exception) {
        throw new ResultInvalidException(field + " out of long range", exception);
      }
    } else {
      throw new ResultInvalidException(field + " must be an integer");
    }
    if (parsed < 0L) {
      throw new ResultInvalidException(field + " must be >= 0");
    }
    return parsed;
  }

  private static int requireNonNegativeInt(Object value, String field) {
    long parsed = requireNonNegativeLong(value, field);
    if (parsed > Integer.MAX_VALUE) {
      throw new ResultInvalidException(field + " out of int range");
    }
    return (int) parsed;
  }

  /**
   * Returns the page sizes of {@code pages[]} by file order and page. One file with several pages
   * has one entry per page: the same {@code fileOrder} and different {@code page}.
   */
  private static Map<PageRef, PageSize> parseAndValidatePages(JsonNode pagesNode) {
    if (pagesNode == null || !pagesNode.isArray() || pagesNode.isEmpty()) {
      throw new ResultInvalidException("notation.json pages must be a non-empty array");
    }
    Map<PageRef, PageSize> pageSizes = new HashMap<>();
    for (int i = 0; i < pagesNode.size(); i++) {
      JsonNode page = pagesNode.get(i);
      if (page == null || !page.isObject()) {
        throw new ResultInvalidException("notation.json pages[%d] must be an object".formatted(i));
      }
      requireJsonUuid(page, "fileId");
      int fileOrder = requireJsonInt(page, "fileOrder");
      if (fileOrder < 0) {
        throw new ResultInvalidException(
            "notation.json pages[%d].fileOrder must be >= 0: %d".formatted(i, fileOrder));
      }
      int pageNumber = optionalPage(page, "notation.json pages[%d]".formatted(i));
      int width = requireJsonInt(page, "width");
      if (width <= 0) {
        throw new ResultInvalidException(
            "notation.json pages[%d].width must be > 0: %d".formatted(i, width));
      }
      int height = requireJsonInt(page, "height");
      if (height <= 0) {
        throw new ResultInvalidException(
            "notation.json pages[%d].height must be > 0: %d".formatted(i, height));
      }
      PageRef pageRef = new PageRef(fileOrder, pageNumber);
      if (pageSizes.putIfAbsent(pageRef, new PageSize(width, height)) != null) {
        throw new ResultInvalidException(
            "Duplicate fileOrder %d and page %d in notation.json pages[]"
                .formatted(fileOrder, pageNumber));
      }
    }
    return pageSizes;
  }

  /**
   * Returns {@code page} of a {@code pages[]} entry or a position: the page inside its file, from
   * 0. A value without the field is page 0, as results written before the field existed have none.
   */
  private static int optionalPage(JsonNode parent, String ownerLabel) {
    JsonNode node = parent.get("page");
    if (node == null) {
      return 0;
    }
    if (!node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < 0) {
      throw new ResultInvalidException("%s.page must be an integer >= 0".formatted(ownerLabel));
    }
    return node.intValue();
  }

  /** Returns the position with {@code page} 0 added when it has none, so stored values have it. */
  private static JsonNode withPage(JsonNode sourcePositionNode) {
    if (!sourcePositionNode.has("page")) {
      ((ObjectNode) sourcePositionNode).put("page", 0);
    }
    return sourcePositionNode;
  }

  private static void validateSourcePosition(
      JsonNode sourcePositionNode, Map<PageRef, PageSize> pageSizes, String ownerLabel) {
    int fileOrder = requireJsonInt(sourcePositionNode, "fileOrder");
    int page = optionalPage(sourcePositionNode, "sourcePosition on " + ownerLabel);
    PageSize pageSize = pageSizes.get(new PageRef(fileOrder, page));
    if (pageSize == null) {
      throw new ResultInvalidException(
          "sourcePosition fileOrder %d and page %d on %s are not present in pages[]"
              .formatted(fileOrder, page, ownerLabel));
    }
    if (!sourcePositionNode.has("bbox")) {
      throw new ResultInvalidException(
          "sourcePosition.bbox is required on %s".formatted(ownerLabel));
    }
    JsonNode bboxNode = sourcePositionNode.get("bbox");
    if (bboxNode.isNull()) {
      return;
    }
    if (!bboxNode.isObject()) {
      throw new ResultInvalidException(
          "sourcePosition.bbox on %s must be null or an object".formatted(ownerLabel));
    }
    int x = requireJsonInt(bboxNode, "x");
    int y = requireJsonInt(bboxNode, "y");
    int width = requireJsonInt(bboxNode, "width");
    int height = requireJsonInt(bboxNode, "height");
    if (x < 0 || y < 0) {
      throw new ResultInvalidException(
          "sourcePosition.bbox x and y on %s must be >= 0 (x=%d, y=%d)"
              .formatted(ownerLabel, x, y));
    }
    if (width <= 0 || height <= 0) {
      throw new ResultInvalidException(
          "sourcePosition.bbox width and height on %s must be > 0 (width=%d, height=%d)"
              .formatted(ownerLabel, width, height));
    }
    if ((long) x + width > pageSize.width() || (long) y + height > pageSize.height()) {
      throw new ResultInvalidException(
          "sourcePosition.bbox on %s (x=%d, y=%d, width=%d, height=%d) exceeds its page (%dx%d)"
              .formatted(ownerLabel, x, y, width, height, pageSize.width(), pageSize.height()));
    }
  }

  private static BigDecimal requireJsonBeatOffset(JsonNode elementNode) {
    JsonNode node = elementNode.get("beatOffset");
    if (node == null || !node.isNumber()) {
      throw new ResultInvalidException("beatOffset must be a number");
    }
    BigDecimal decimal = node.decimalValue();
    double asDouble = decimal.doubleValue();
    if (!Double.isFinite(asDouble) || decimal.compareTo(BigDecimal.ZERO) < 0) {
      throw new ResultInvalidException("beatOffset must be a finite number >= 0");
    }
    int scale = decimal.stripTrailingZeros().scale();
    if (scale > MAX_BEAT_OFFSET_SCALE) {
      throw new ResultInvalidException(
          "beatOffset must have at most %d decimal places: %s"
              .formatted(MAX_BEAT_OFFSET_SCALE, decimal.toPlainString()));
    }
    return decimal;
  }

  private static int requireJsonInt(JsonNode parent, String field) {
    JsonNode node = parent.get(field);
    if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
      throw new ResultInvalidException(field + " must be an integer");
    }
    return node.intValue();
  }

  private static double requireJsonNonNegativeDouble(JsonNode parent, String field) {
    JsonNode node = parent.get(field);
    if (node == null || !node.isNumber()) {
      throw new ResultInvalidException(field + " must be a number");
    }
    double value = node.decimalValue().doubleValue();
    if (!Double.isFinite(value) || value < 0.0) {
      throw new ResultInvalidException(field + " must be a finite number >= 0");
    }
    return value;
  }

  private static String requireJsonNonBlankString(JsonNode parent, String field) {
    JsonNode node = parent.get(field);
    if (node == null || !node.isString()) {
      throw new ResultInvalidException(field + " must be a string");
    }
    String text = node.asString();
    if (text.isBlank()) {
      throw new ResultInvalidException(field + " must not be blank");
    }
    validatePostgresSafeString(text, field);
    return text;
  }

  private static void validateStableKeyLength(String stableKey, String owner) {
    if (stableKey.getBytes(StandardCharsets.UTF_8).length > MAX_STABLE_KEY_UTF8_BYTES) {
      throw new ResultInvalidException(
          "%s stableKey exceeds maximum length of %d UTF-8 bytes"
              .formatted(owner, MAX_STABLE_KEY_UTF8_BYTES));
    }
  }

  private static void validatePostgresSafeString(String text, String field) {
    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      if (ch == '\0') {
        throw new ResultInvalidException(field + " must not contain NUL character");
      }
      if (Character.isHighSurrogate(ch)) {
        if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
          throw new ResultInvalidException(field + " contains an unpaired high surrogate");
        }
        i++;
      } else if (Character.isLowSurrogate(ch)) {
        throw new ResultInvalidException(field + " contains an unpaired low surrogate");
      }
    }
  }

  private static void validateJsonbSafe(JsonNode rootNode, String rootField) {
    Deque<DepthNode> stack = new ArrayDeque<>();
    stack.push(new DepthNode(rootNode, 0));
    while (!stack.isEmpty()) {
      DepthNode current = stack.pop();
      if (current.depth() > MAX_JSONB_DEPTH) {
        throw new ResultInvalidException(
            "%s exceeds maximum nesting depth of %d".formatted(rootField, MAX_JSONB_DEPTH));
      }
      JsonNode node = current.node();
      if (node.isString()) {
        validatePostgresSafeString(node.asString(), rootField);
      } else if (node.isObject()) {
        int nextDepth = current.depth() + 1;
        for (Map.Entry<String, JsonNode> entry : node.properties()) {
          validatePostgresSafeString(entry.getKey(), rootField + " key");
          stack.push(new DepthNode(entry.getValue(), nextDepth));
        }
      } else if (node.isArray()) {
        int nextDepth = current.depth() + 1;
        for (JsonNode child : node) {
          stack.push(new DepthNode(child, nextDepth));
        }
      }
    }
  }

  private static UUID requireJsonUuid(JsonNode parent, String field) {
    String text = requireJsonNonBlankString(parent, field);
    try {
      return UUID.fromString(text);
    } catch (IllegalArgumentException exception) {
      throw new ResultInvalidException(field + " must be a valid UUID: " + text, exception);
    }
  }

  private static JsonNode requireJsonObject(JsonNode parent, String field) {
    JsonNode node = parent.get(field);
    if (node == null || !node.isObject()) {
      throw new ResultInvalidException(field + " must be a JSON object");
    }
    return node;
  }

  private static ElementType parseElementType(JsonNode elementNode) {
    String raw = requireJsonNonBlankString(elementNode, "elementType");
    try {
      return ElementType.valueOf(raw);
    } catch (IllegalArgumentException exception) {
      throw new ResultInvalidException("Unsupported elementType: " + raw, exception);
    }
  }

  private static RecognitionStatus parseRecognitionStatus(JsonNode elementNode) {
    String raw = requireJsonNonBlankString(elementNode, "recognitionStatus");
    return switch (raw) {
      case "RECOGNIZED" -> RecognitionStatus.RECOGNIZED;
      case "UNCERTAIN" -> RecognitionStatus.UNCERTAIN;
      default ->
          throw new ResultInvalidException(
              "Worker recognitionStatus must be RECOGNIZED or UNCERTAIN, got: " + raw);
    };
  }

  private static void validateOptionalConfidence(JsonNode elementNode) {
    JsonNode confidence = elementNode.get("confidence");
    if (confidence == null || confidence.isNull()) {
      return;
    }
    if (!confidence.isNumber()) {
      throw new ResultInvalidException("confidence must be a number or null");
    }
    double value = confidence.decimalValue().doubleValue();
    if (!Double.isFinite(value) || value < 0.0 || value > 1.0) {
      throw new ResultInvalidException("confidence must be between 0 and 1: " + value);
    }
  }

  private static String sha256Hex(byte[] bytes) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(bytes));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 algorithm unavailable", exception);
    }
  }

  private record DepthNode(JsonNode node, int depth) {}

  private record EventMetadata(NotationRef notation, SummaryCounts summary) {}

  private record NotationRef(String key, long byteSize, String sha256) {}

  private record SummaryCounts(
      int partCount, int measureCount, int elementCount, int uncertainElementCount) {}

  private record ParsedNotation(List<ParsedPart> parts, List<String> distinctJsonbValues) {}

  private record ParsedPart(int partIndex, UUID scorePartId, List<ParsedMeasure> measures) {}

  private record ParsedMeasure(
      String stableKey,
      String displayNumber,
      int playOrder,
      String sourcePositionJson,
      List<ParsedElement> elements) {}

  /** One page of an original file: the pair that {@code pages[]} and positions are matched by. */
  private record PageRef(int fileOrder, int page) {}

  /** Pixel size of one page in {@code pages[]}. */
  private record PageSize(int width, int height) {}

  private record ParsedElement(
      String stableKey,
      ElementType elementType,
      double beatOffset,
      double duration,
      String valuePayloadJson,
      String sourcePositionJson,
      RecognitionStatus recognitionStatus) {}
}
