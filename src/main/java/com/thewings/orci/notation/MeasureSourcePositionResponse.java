package com.thewings.orci.notation;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;

/**
 * Schema {@code MeasureSourcePosition}: where a measure sits in the original score.
 *
 * @param fileOrder the original file, equal to {@code ScoreFile.fileOrder}
 * @param page page inside that file, from 0; an image file has page 0 only
 * @param bbox area of the measure on that page, or {@code null} when the area is unknown
 */
@Schema(name = "MeasureSourcePosition")
public record MeasureSourcePositionResponse(int fileOrder, int page, PixelBoxResponse bbox) {

  /**
   * Returns the position of a stored {@code sourcePosition} object. Recognition stores {@code
   * fileOrder} and {@code page} as integers and {@code bbox} as an object or JSON null.
   */
  static MeasureSourcePositionResponse of(Map<String, Object> stored) {
    return new MeasureSourcePositionResponse(
        ((Number) stored.get("fileOrder")).intValue(),
        ((Number) stored.get("page")).intValue(),
        stored.get("bbox") instanceof Map<?, ?> box ? PixelBoxResponse.of(box) : null);
  }
}
