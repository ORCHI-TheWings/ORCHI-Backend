package com.thewings.orci.score.ai;

import com.thewings.orci.common.storage.ObjectInfo;
import com.thewings.orci.common.storage.ObjectStore;
import com.thewings.orci.jobs.JobType;
import com.thewings.orci.jobs.spi.JobInputSource;
import com.thewings.orci.score.ScoreFile;
import com.thewings.orci.score.ScoreFileRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Supplies {@code sources[]} for {@link JobType#RECOGNITION} job requests from registered {@link
 * ScoreFile} rows and their object storage metadata (AI integration specification section 5.1).
 */
@Component
public class RecognitionInputSource implements JobInputSource {

  private static final Map<String, String> EXT_TO_CONTENT_TYPE =
      Map.of(
          "jpg", "image/jpeg",
          "jpeg", "image/jpeg",
          "png", "image/png",
          "heic", "image/heic",
          "pdf", "application/pdf");

  private final ScoreFileRepository scoreFiles;
  private final ObjectStore objectStore;
  private final String bucket;

  /** Creates a recognition input source backed by {@code scoreFiles} and {@code objectStore}. */
  public RecognitionInputSource(
      ScoreFileRepository scoreFiles,
      ObjectStore objectStore,
      @Value("${orci.storage.bucket:orci}") String bucket) {
    this.scoreFiles = Objects.requireNonNull(scoreFiles, "scoreFiles");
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
      throw new IllegalStateException("No score files registered for version " + versionId);
    }

    List<Map<String, Object>> sources = new ArrayList<>(files.size());
    for (ScoreFile file : files) {
      String key = file.getFileUri();
      ObjectInfo info =
          objectStore
              .head(key)
              .orElseThrow(
                  () ->
                      new IllegalStateException("Score file object not found in storage: " + key));
      String contentType = resolveContentType(info.contentType(), key);

      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("fileId", file.getId().toString());
      entry.put("fileOrder", file.getFileOrder());
      entry.put("bucket", bucket);
      entry.put("key", key);
      entry.put("contentType", contentType);
      entry.put("byteSize", info.contentLength());
      sources.add(Map.copyOf(entry));
    }

    return Map.of("sources", List.copyOf(sources));
  }

  private static String resolveContentType(String storedContentType, String key) {
    if (storedContentType != null && !storedContentType.isBlank()) {
      return storedContentType;
    }
    int dot = key.lastIndexOf('.');
    if (dot >= 0 && dot + 1 < key.length()) {
      String ext = key.substring(dot + 1).toLowerCase(Locale.ROOT);
      String mapped = EXT_TO_CONTENT_TYPE.get(ext);
      if (mapped != null) {
        return mapped;
      }
    }
    throw new IllegalStateException("Unable to determine content type for key: " + key);
  }
}
