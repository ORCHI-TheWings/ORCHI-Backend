package com.thewings.orchi.score.file;

import com.thewings.orchi.score.FileType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * One file entry in the body of {@code POST /score-versions/{versionId}/score-files/upload-urls}.
 *
 * @param fileType kind of file ({@code PDF} or {@code IMAGE})
 * @param contentType MIME content type
 * @param byteSize exact file size in bytes
 * @param fileOrder zero-based page order within the version
 */
@Schema(name = "ScoreFileUploadUrlRequestItem")
public record ScoreFileUploadUrlRequestItem(
    @NotNull FileType fileType,
    @NotBlank String contentType,
    @NotNull @Min(1) Long byteSize,
    @NotNull @Min(0) Integer fileOrder)
    implements OrderedFileItem {}
