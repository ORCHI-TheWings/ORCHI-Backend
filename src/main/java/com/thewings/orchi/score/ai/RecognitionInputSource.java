package com.thewings.orchi.score.ai;

import com.thewings.orchi.common.storage.ObjectInfo;
import com.thewings.orchi.common.storage.ObjectStore;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.jobs.spi.JobInputSource;
import com.thewings.orchi.jobs.transport.JobInputException;
import com.thewings.orchi.score.ScoreFile;
import com.thewings.orchi.score.ScoreFileRepository;
import com.thewings.orchi.score.ScorePart;
import com.thewings.orchi.score.ScorePartRepository;
import com.thewings.orchi.score.ScoreVersionRepository;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Supplies {@code sources[]} and {@code parts[]} for {@link JobType#RECOGNITION} job requests from
 * registered {@link ScoreFile} and {@link ScorePart} rows and their object storage metadata (AI
 * integration specification section 5.1, Contract C-C2).
 *
 * <p>Enforces contract 2 preconditions before publishing: exactly one source file, existing object
 * in storage with positive byte size, {@code image/jpeg} or {@code image/png} content type, and at
 * least one {@link ScorePart}. Permanent violations throw {@link JobInputException} with the
 * matching section 5.3 error code; transient storage I/O errors propagate as {@link
 * com.thewings.orchi.common.storage.StorageException}.
 */
@Component
public class RecognitionInputSource implements JobInputSource {

  /** Content types permitted by AI integration specification section 5.1 (contract 2). */
  private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of("image/jpeg", "image/png");

  private static final Map<String, String> EXT_TO_CONTENT_TYPE =
      Map.of(
          "jpg", "image/jpeg",
          "jpeg", "image/jpeg",
          "png", "image/png",
          "heic", "image/heic",
          "pdf", "application/pdf");

  private final ScoreFileRepository scoreFiles;
  private final ScoreVersionRepository scoreVersions;
  private final ScorePartRepository scoreParts;
  private final ObjectStore objectStore;
  private final String bucket;

  /** Creates a recognition input source backed by score repositories and {@code objectStore}. */
  public RecognitionInputSource(
      ScoreFileRepository scoreFiles,
      ScoreVersionRepository scoreVersions,
      ScorePartRepository scoreParts,
      ObjectStore objectStore,
      @Value("${orchi.storage.bucket:orchi}") String bucket) {
    this.scoreFiles = Objects.requireNonNull(scoreFiles, "scoreFiles");
    this.scoreVersions = Objects.requireNonNull(scoreVersions, "scoreVersions");
    this.scoreParts = Objects.requireNonNull(scoreParts, "scoreParts");
    this.objectStore = Objects.requireNonNull(objectStore, "objectStore");
    if (bucket == null || bucket.isBlank()) {
      throw new IllegalArgumentException("bucket must not be blank");
    }
    this.bucket = bucket;
  }

  @Override
  public JobType type() {
    return JobType.RECOGNITION;
  }

  @Override
  public Map<String, Object> input(UUID versionId) {
    Objects.requireNonNull(versionId, "versionId");
    List<ScoreFile> files = scoreFiles.findByVersionIdOrderByFileOrderAsc(versionId);
    if (files.isEmpty()) {
      throw new JobInputException(
          JobInputException.SOURCE_NOT_FOUND, "No score files registered for version " + versionId);
    }
    if (files.size() != 1) {
      throw new JobInputException(
          JobInputException.INVALID_REQUEST,
          "Contract 2 recognition requires exactly 1 source file, found "
              + files.size()
              + " for version "
              + versionId);
    }

    ScoreFile file = files.get(0);
    String key = file.getFileUri();
    if (key == null || key.isBlank()) {
      throw new JobInputException(
          JobInputException.INVALID_SOURCE,
          "Score file " + file.getId() + " has a blank object key");
    }

    ObjectInfo info =
        objectStore
            .head(key)
            .orElseThrow(
                () ->
                    new JobInputException(
                        JobInputException.SOURCE_NOT_FOUND,
                        "Score file object not found in storage: " + key));
    if (info.contentLength() <= 0L) {
      throw new JobInputException(
          JobInputException.INVALID_SOURCE,
          "Score file object has non-positive byte size (" + info.contentLength() + "): " + key);
    }

    String contentType = resolveContentType(info.contentType(), key);
    if (!ALLOWED_CONTENT_TYPES.contains(contentType)) {
      throw new JobInputException(
          JobInputException.INVALID_SOURCE,
          "Unsupported recognition source contentType '"
              + contentType
              + "' for key "
              + key
              + " (contract 2 allows image/jpeg or image/png)");
    }

    UUID scoreId =
        scoreVersions
            .findScoreIdById(versionId)
            .orElseThrow(
                () ->
                    new JobInputException(
                        JobInputException.INVALID_REQUEST, "ScoreVersion not found: " + versionId));
    List<ScorePart> scorePartList = scoreParts.findByScoreIdOrderByIdAsc(scoreId);
    if (scorePartList.isEmpty()) {
      throw new JobInputException(
          JobInputException.INVALID_REQUEST, "Score " + scoreId + " has no parts");
    }
    List<Map<String, Object>> parts = new ArrayList<>(scorePartList.size());
    for (int partIndex = 0; partIndex < scorePartList.size(); partIndex++) {
      ScorePart scorePart = scorePartList.get(partIndex);
      Map<String, Object> partEntry = new LinkedHashMap<>();
      partEntry.put("partIndex", partIndex);
      partEntry.put("scorePartId", scorePart.getId().toString());
      partEntry.put("name", scorePart.getPartName());
      parts.add(Collections.unmodifiableMap(partEntry));
    }

    Map<String, Object> entry = new LinkedHashMap<>();
    entry.put("fileId", file.getId().toString());
    entry.put("fileOrder", file.getFileOrder());
    entry.put("bucket", bucket);
    entry.put("key", key);
    entry.put("contentType", contentType);
    entry.put("byteSize", info.contentLength());

    Map<String, Object> result = new LinkedHashMap<>();
    result.put("sources", List.of(Collections.unmodifiableMap(entry)));
    result.put("parts", List.copyOf(parts));
    return Collections.unmodifiableMap(result);
  }

  private static String resolveContentType(String storedContentType, String key) {
    if (storedContentType != null && !storedContentType.isBlank()) {
      String normalized = normalizeContentType(storedContentType);
      if (!normalized.isEmpty()) {
        return normalized;
      }
    }
    int dot = key.lastIndexOf('.');
    if (dot >= 0 && dot + 1 < key.length()) {
      String ext = key.substring(dot + 1).toLowerCase(Locale.ROOT);
      String mapped = EXT_TO_CONTENT_TYPE.get(ext);
      if (mapped != null) {
        return mapped;
      }
    }
    throw new JobInputException(
        JobInputException.INVALID_SOURCE, "Unable to determine content type for key: " + key);
  }

  private static String normalizeContentType(String raw) {
    int semicolon = raw.indexOf(';');
    String mediaType = semicolon >= 0 ? raw.substring(0, semicolon) : raw;
    return mediaType.trim().toLowerCase(Locale.ROOT);
  }
}
