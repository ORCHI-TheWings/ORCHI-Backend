package com.thewings.orchi.score.file;

import com.thewings.orchi.score.FileType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * One file entry in the body of {@code POST /score-versions/{versionId}/score-files}.
 *
 * @param objectKey upload key previously returned by {@code createScoreFileUploadUrls}
 * @param fileType kind of file ({@code PDF} or {@code IMAGE})
 * @param fileOrder page order within the version
 */
@Schema(name = "ScoreFileCreateRequestItem")
public record ScoreFileCreateRequestItem(
    @NotBlank String objectKey, @NotNull FileType fileType, @NotNull @Min(0) Integer fileOrder)
    implements OrderedFileItem {}
