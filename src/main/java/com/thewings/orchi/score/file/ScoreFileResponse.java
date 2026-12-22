package com.thewings.orchi.score.file;

import com.thewings.orchi.common.storage.PresignedDownload;
import com.thewings.orchi.score.FileType;
import com.thewings.orchi.score.ScoreFile;
import io.swagger.v3.oas.annotations.media.Schema;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

/**
 * Schema {@code ScoreFile}: an original file of a score version with a fresh presigned download
 * URL.
 *
 * @param fileId the file
 * @param versionId the score version
 * @param fileUri immutable final object key
 * @param fileType kind of file
 * @param fileOrder page order
 * @param downloadUrl presigned GET URL
 * @param downloadUrlExpiresAt download URL expiration timestamp in UTC
 */
@Schema(name = "ScoreFile")
public record ScoreFileResponse(
    UUID fileId,
    UUID versionId,
    String fileUri,
    FileType fileType,
    int fileOrder,
    URI downloadUrl,
    Instant downloadUrlExpiresAt) {

  /** Builds a response from {@code file} and a fresh {@code download} URL. */
  public static ScoreFileResponse of(ScoreFile file, PresignedDownload download) {
    return new ScoreFileResponse(
        file.getId(),
        file.getVersionId(),
        file.getFileUri(),
        file.getFileType(),
        file.getFileOrder(),
        download.url(),
        download.expiresAt());
  }
}
