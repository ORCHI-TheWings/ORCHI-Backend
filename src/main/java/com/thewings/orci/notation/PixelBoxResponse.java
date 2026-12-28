package com.thewings.orci.notation;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;

/**
 * Schema {@code PixelBox}: a rectangle in pixels of an original page, with the origin at the top
 * left of the page.
 *
 * @param x left edge
 * @param y top edge
 * @param width width
 * @param height height
 */
@Schema(name = "PixelBox")
public record PixelBoxResponse(int x, int y, int width, int height) {

  /** Returns the box of a stored {@code bbox} object, whose four values are integers. */
  static PixelBoxResponse of(Map<?, ?> stored) {
    return new PixelBoxResponse(
        ((Number) stored.get("x")).intValue(),
        ((Number) stored.get("y")).intValue(),
        ((Number) stored.get("width")).intValue(),
        ((Number) stored.get("height")).intValue());
  }
}
