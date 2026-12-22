package com.thewings.orchi.score.file;

import io.swagger.v3.oas.annotations.media.Schema;
import java.net.URI;
import java.time.Instant;

/**
 * Schema {@code ScoreFileUploadUrl}: one presigned upload URL issued for a score file.
 *
 * @param uploadUrl S3 presigned PUT URL
 * @param objectKey issued upload key under {@code uploads/{versionId}/{userId}/}
 * @param expiresAt expiration timestamp in UTC
 */
@Schema(name = "ScoreFileUploadUrl")
public record ScoreFileUploadUrlResponse(URI uploadUrl, String objectKey, Instant expiresAt) {}
