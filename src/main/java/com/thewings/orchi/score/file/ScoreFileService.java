package com.thewings.orchi.score.file;

import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.storage.ObjectInfo;
import com.thewings.orchi.common.storage.ObjectNotFoundException;
import com.thewings.orchi.common.storage.ObjectStore;
import com.thewings.orchi.common.storage.PresignedUpload;
import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.JobType;
import com.thewings.orchi.score.FileType;
import com.thewings.orchi.score.Score;
import com.thewings.orchi.score.ScoreFile;
import com.thewings.orchi.score.ScoreFileRepository;
import com.thewings.orchi.score.ScoreLock;
import com.thewings.orchi.score.ScoreRepository;
import com.thewings.orchi.score.ScoreVersion;
import com.thewings.orchi.score.ScoreVersionRepository;
import com.thewings.orchi.score.access.ScoreAccess;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Score file operations ({@code /score-versions/{versionId}/score-files}, upload URL issuance and
 * {@code /score-files/{fileId}}).
 *
 * <p>Upload keys encode {@code uploads/{versionId}/{userId}/{uuid}_{order}_{byteSize}.{ext}} so
 * registration can verify ownership, declared page order, exact byte size, content type and magic
 * bytes before copying to the immutable key {@code
 * scores/{scoreId}/versions/{versionId}/files/{order}.{ext}} and submitting one {@code RECOGNITION}
 * job in the same transaction.
 */
@Service
public class ScoreFileService {

  private static final Logger LOG = LoggerFactory.getLogger(ScoreFileService.class);

  private static final Pattern UPLOAD_FILE_PATTERN =
      Pattern.compile(
          "^([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})"
              + "_(\\d+)_(\\d+)\\.(jpg|png|heic|pdf)$");

  private static final Map<String, String> CONTENT_TYPE_TO_EXT =
      Map.of(
          "image/jpeg", "jpg",
          "image/png", "png",
          "image/heic", "heic",
          "application/pdf", "pdf");

  private static final Map<String, String> EXT_TO_CONTENT_TYPE =
      Map.of(
          "jpg", "image/jpeg",
          "png", "image/png",
          "heic", "image/heic",
          "pdf", "application/pdf");

  private final ScoreRepository scores;
  private final ScoreVersionRepository versions;
  private final ScoreFileRepository files;
  private final ScoreLock scoreLock;
  private final ScoreAccess scoreAccess;
  private final ObjectStore objectStore;
  private final JobService jobService;
  private final UploadProperties uploadProperties;
  private final Duration urlTtl;

  ScoreFileService(
      ScoreRepository scores,
      ScoreVersionRepository versions,
      ScoreFileRepository files,
      ScoreLock scoreLock,
      ScoreAccess scoreAccess,
      ObjectStore objectStore,
      JobService jobService,
      UploadProperties uploadProperties,
      @Value("${orchi.storage.url-ttl:10m}") Duration urlTtl) {
    this.scores = scores;
    this.versions = versions;
    this.files = files;
    this.scoreLock = scoreLock;
    this.scoreAccess = scoreAccess;
    this.objectStore = objectStore;
    this.jobService = jobService;
    this.uploadProperties = uploadProperties;
    this.urlTtl = urlTtl;
  }

  /**
   * Returns every original file of {@code versionId} ordered by page order ({@code
   * VERSION_VIEWER}).
   */
  @Transactional(readOnly = true)
  public List<ScoreFileResponse> listScoreFiles(UUID callerId, UUID versionId) {
    scoreAccess.requireVersionViewer(callerId, versionId);
    return files.findByVersionIdOrderByFileOrderAsc(versionId).stream()
        .map(this::toResponse)
        .toList();
  }

  /** Returns one original file with a fresh presigned download URL ({@code VERSION_VIEWER}). */
  @Transactional(readOnly = true)
  public ScoreFileResponse getScoreFile(UUID callerId, UUID fileId) {
    ScoreFile file =
        files.findById(fileId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireVersionViewer(callerId, file.getVersionId());
    return toResponse(file);
  }

  /**
   * Validates upload limits and issues presigned PUT URLs for {@code versionId} ({@code
   * AUTHOR(v)}).
   *
   * @throws DomainException {@code 400 UPLOAD_LIMIT_EXCEEDED} when count, content type, size or
   *     mixed-type rules are exceeded; {@code 400 UPLOAD_MISMATCH} when {@code fileType} disagrees
   *     with {@code contentType} or {@code fileOrder} duplicates; {@code 409 NOT_DRAFT}, {@code 409
   *     DERIVED_VERSION} or {@code 409 FILES_ALREADY_REGISTERED}
   */
  @Transactional(readOnly = true)
  public List<ScoreFileUploadUrlResponse> createScoreFileUploadUrls(
      UUID callerId, UUID versionId, List<ScoreFileUploadUrlRequestItem> items) {
    ScoreVersion version =
        versions.findById(versionId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    Score score =
        scores
            .findById(version.getScoreId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireAuthor(callerId, version, score);
    requireAcceptsFileRegistration(version);

    validateUploadBatchLimits(items);

    List<ScoreFileUploadUrlResponse> responses = new ArrayList<>(items.size());
    for (ScoreFileUploadUrlRequestItem item : items) {
      String contentType = normalizeContentType(item.contentType());
      String ext = CONTENT_TYPE_TO_EXT.get(contentType);
      String objectKey =
          uploadPrefix(versionId, callerId)
              + Ids.next()
              + "_"
              + item.fileOrder()
              + "_"
              + item.byteSize()
              + "."
              + ext;
      PresignedUpload presigned =
          objectStore.presignPut(objectKey, contentType, item.byteSize(), urlTtl);
      responses.add(
          new ScoreFileUploadUrlResponse(presigned.url(), objectKey, presigned.expiresAt()));
    }
    return responses;
  }

  /**
   * Verifies uploaded objects, copies them to immutable final keys, registers all {@link ScoreFile}
   * rows and queues one {@code RECOGNITION} job in one transaction ({@code AUTHOR(v)}).
   *
   * <p>Upload keys are deleted after commit so a rolled-back transaction never loses the client's
   * uploaded bytes; copied final keys are cleaned up if the transaction rolls back.
   */
  @Transactional
  public List<ScoreFileResponse> createScoreFiles(
      UUID callerId, UUID versionId, List<ScoreFileCreateRequestItem> items) {
    ScoreVersion version = scoreLock.acquireVersion(versionId);
    Score score =
        scores
            .findById(version.getScoreId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireAuthor(callerId, version, score);
    requireAcceptsFileRegistration(version);

    List<ValidatedUpload> validated = validateUploadedObjects(callerId, version, items);
    validated.sort(Comparator.comparingInt(ValidatedUpload::fileOrder));

    List<String> copiedFinalKeys = new ArrayList<>(validated.size());
    List<String> uploadKeysToDelete = new ArrayList<>(validated.size());
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            for (String uploadKey : uploadKeysToDelete) {
              try {
                objectStore.delete(uploadKey);
              } catch (RuntimeException exception) {
                LOG.warn("Failed to delete temporary upload object {}", uploadKey, exception);
              }
            }
          }

          @Override
          public void afterCompletion(int status) {
            if (status != STATUS_COMMITTED) {
              deleteCopiedFinalKeysQuietly(copiedFinalKeys);
            }
          }
        });

    List<ScoreFile> saved = new ArrayList<>(validated.size());
    for (ValidatedUpload upload : validated) {
      String finalKey = finalKey(version.getScoreId(), versionId, upload.fileOrder(), upload.ext());
      try {
        objectStore.copy(upload.objectKey(), finalKey);
      } catch (ObjectNotFoundException exception) {
        deleteCopiedFinalKeysQuietly(copiedFinalKeys);
        copiedFinalKeys.clear();
        throw new DomainException(ApiErrorCode.UPLOAD_MISMATCH);
      }
      copiedFinalKeys.add(finalKey);
      try {
        // Re-verify the copied final object to close the TOCTOU window between pre-copy checks
        // and the server-side copy (the client still holds the presigned upload PUT URL).
        verifyObjectMatches(
            finalKey, upload.expectedByteSize(), upload.expectedContentType(), upload.ext());
      } catch (DomainException exception) {
        deleteCopiedFinalKeysQuietly(copiedFinalKeys);
        copiedFinalKeys.clear();
        throw exception;
      }
      uploadKeysToDelete.add(upload.objectKey());
      saved.add(
          files.save(new ScoreFile(versionId, finalKey, upload.fileType(), upload.fileOrder())));
    }
    files.flush();

    jobService.submit(JobType.RECOGNITION, versionId, null);
    return saved.stream().map(this::toResponse).toList();
  }

  private void deleteCopiedFinalKeysQuietly(List<String> finalKeys) {
    for (String finalKey : finalKeys) {
      try {
        objectStore.delete(finalKey);
      } catch (RuntimeException exception) {
        LOG.warn("Failed to clean up copied object {} after failure", finalKey, exception);
      }
    }
  }

  private void requireAcceptsFileRegistration(ScoreVersion version) {
    if (!version.isDraft()) {
      throw new DomainException(ApiErrorCode.NOT_DRAFT);
    }
    if (version.isDerived()) {
      throw new DomainException(ApiErrorCode.DERIVED_VERSION);
    }
    if (files.existsByVersionId(version.getId())) {
      throw new DomainException(ApiErrorCode.FILES_ALREADY_REGISTERED);
    }
  }

  private void validateUploadBatchLimits(List<ScoreFileUploadUrlRequestItem> items) {
    if (items.size() > uploadProperties.maxFiles()) {
      throw new DomainException(ApiErrorCode.UPLOAD_LIMIT_EXCEEDED);
    }
    FileType batchFileType = null;
    Set<Integer> seenOrders = new HashSet<>();
    for (ScoreFileUploadUrlRequestItem item : items) {
      String contentType = normalizeContentType(item.contentType());
      if (!uploadProperties.allowedContentTypes().contains(contentType)) {
        throw new DomainException(ApiErrorCode.UPLOAD_LIMIT_EXCEEDED);
      }
      if (!matchesFileType(item.fileType(), contentType)) {
        throw new DomainException(ApiErrorCode.UPLOAD_MISMATCH);
      }
      if (item.byteSize() > uploadProperties.maxBytesFor(contentType)) {
        throw new DomainException(ApiErrorCode.UPLOAD_LIMIT_EXCEEDED);
      }
      if (batchFileType == null) {
        batchFileType = item.fileType();
      } else if (batchFileType != item.fileType()) {
        throw new DomainException(ApiErrorCode.UPLOAD_LIMIT_EXCEEDED);
      }
      if (item.fileType() == FileType.PDF && items.size() > 1) {
        throw new DomainException(ApiErrorCode.UPLOAD_LIMIT_EXCEEDED);
      }
      if (!seenOrders.add(item.fileOrder())) {
        throw new DomainException(ApiErrorCode.UPLOAD_MISMATCH);
      }
    }
  }

  private List<ValidatedUpload> validateUploadedObjects(
      UUID callerId, ScoreVersion version, List<ScoreFileCreateRequestItem> items) {
    if (items.size() > uploadProperties.maxFiles()) {
      throw new DomainException(ApiErrorCode.UPLOAD_LIMIT_EXCEEDED);
    }
    String expectedPrefix = uploadPrefix(version.getId(), callerId);
    FileType batchFileType = null;
    Set<Integer> seenOrders = new HashSet<>();
    Set<String> seenKeys = new HashSet<>();
    List<ValidatedUpload> result = new ArrayList<>(items.size());

    for (ScoreFileCreateRequestItem item : items) {
      if (!seenKeys.add(item.objectKey()) || !seenOrders.add(item.fileOrder())) {
        throw new DomainException(ApiErrorCode.UPLOAD_MISMATCH);
      }
      if (batchFileType == null) {
        batchFileType = item.fileType();
      } else if (batchFileType != item.fileType()) {
        throw new DomainException(ApiErrorCode.UPLOAD_LIMIT_EXCEEDED);
      }
      if (item.fileType() == FileType.PDF && items.size() > 1) {
        throw new DomainException(ApiErrorCode.UPLOAD_LIMIT_EXCEEDED);
      }

      ParsedUploadKey parsed = parseUploadKey(item.objectKey(), expectedPrefix);
      if (parsed.byteSize() < 1L
          || parsed.byteSize() > uploadProperties.maxBytesFor(parsed.contentType())
          || !uploadProperties.allowedContentTypes().contains(parsed.contentType())) {
        throw new DomainException(ApiErrorCode.UPLOAD_LIMIT_EXCEEDED);
      }
      if (parsed.fileOrder() != item.fileOrder()
          || !matchesFileType(item.fileType(), parsed.contentType())) {
        throw new DomainException(ApiErrorCode.UPLOAD_MISMATCH);
      }

      verifyObjectMatches(item.objectKey(), parsed.byteSize(), parsed.contentType(), parsed.ext());

      result.add(
          new ValidatedUpload(
              item.objectKey(),
              item.fileType(),
              item.fileOrder(),
              parsed.ext(),
              parsed.byteSize(),
              parsed.contentType()));
    }
    return result;
  }

  private void verifyObjectMatches(
      String key, long expectedByteSize, String expectedContentType, String ext) {
    ObjectInfo info =
        objectStore.head(key).orElseThrow(() -> new DomainException(ApiErrorCode.UPLOAD_MISMATCH));
    if (info.contentLength() != expectedByteSize) {
      throw new DomainException(ApiErrorCode.UPLOAD_MISMATCH);
    }
    if (info.contentType() != null
        && !normalizeContentType(info.contentType()).equals(expectedContentType)) {
      throw new DomainException(ApiErrorCode.UPLOAD_MISMATCH);
    }
    byte[] header;
    try {
      header = objectStore.readRange(key, 0L, FileSignatures.HEADER_BYTES);
    } catch (ObjectNotFoundException exception) {
      throw new DomainException(ApiErrorCode.UPLOAD_MISMATCH);
    }
    if (!FileSignatures.matches(ext, header)) {
      throw new DomainException(ApiErrorCode.UPLOAD_MISMATCH);
    }
  }

  private static ParsedUploadKey parseUploadKey(String objectKey, String expectedPrefix) {
    if (!objectKey.startsWith(expectedPrefix)) {
      throw new DomainException(ApiErrorCode.UNKNOWN_UPLOAD);
    }
    String fileName = objectKey.substring(expectedPrefix.length());
    Matcher matcher = UPLOAD_FILE_PATTERN.matcher(fileName);
    if (!matcher.matches()) {
      throw new DomainException(ApiErrorCode.UNKNOWN_UPLOAD);
    }
    int order;
    long byteSize;
    try {
      order = Integer.parseInt(matcher.group(2));
      byteSize = Long.parseLong(matcher.group(3));
    } catch (NumberFormatException exception) {
      throw new DomainException(ApiErrorCode.UNKNOWN_UPLOAD);
    }
    String ext = matcher.group(4);
    String contentType = EXT_TO_CONTENT_TYPE.get(ext);
    return new ParsedUploadKey(order, byteSize, ext, contentType);
  }

  private static String normalizeContentType(String contentType) {
    int semicolon = contentType.indexOf(';');
    String mediaType = semicolon < 0 ? contentType : contentType.substring(0, semicolon);
    return mediaType.trim().toLowerCase(Locale.ROOT);
  }

  private static boolean matchesFileType(FileType fileType, String contentType) {
    return switch (fileType) {
      case PDF -> "application/pdf".equals(contentType);
      case IMAGE ->
          "image/jpeg".equals(contentType)
              || "image/png".equals(contentType)
              || "image/heic".equals(contentType);
    };
  }

  private static String uploadPrefix(UUID versionId, UUID userId) {
    return "uploads/" + versionId + "/" + userId + "/";
  }

  private static String finalKey(UUID scoreId, UUID versionId, int fileOrder, String ext) {
    return "scores/" + scoreId + "/versions/" + versionId + "/files/" + fileOrder + "." + ext;
  }

  private ScoreFileResponse toResponse(ScoreFile file) {
    return ScoreFileResponse.of(file, objectStore.presignGet(file.getFileUri(), urlTtl));
  }

  private record ParsedUploadKey(int fileOrder, long byteSize, String ext, String contentType) {}

  private record ValidatedUpload(
      String objectKey,
      FileType fileType,
      int fileOrder,
      String ext,
      long expectedByteSize,
      String expectedContentType) {}
}
