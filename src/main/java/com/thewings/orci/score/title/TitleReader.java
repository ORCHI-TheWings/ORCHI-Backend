package com.thewings.orci.score.title;

import com.thewings.orci.common.error.DomainException;
import java.util.Optional;

/**
 * Reads the title printed on the first page of a score. The implementation calls the title
 * recognition API of the AI server (AI integration specification §5.7).
 */
public interface TitleReader {

  /**
   * Reads the title of one page image.
   *
   * @param image bytes of one JPEG or PNG image
   * @param contentType {@code image/jpeg} or {@code image/png}
   * @return the title as it was read, with a line break between its lines; empty when no title was
   *     found or the reading is not trusted
   * @throws DomainException {@code 503 TITLE_RECOGNITION_UNAVAILABLE} when recognition is switched
   *     off or the AI server did not answer in time, {@code 400 INVALID_IMAGE} when the bytes are
   *     not an image, {@code 413} when the image is larger than the AI server accepts
   */
  Optional<String> read(byte[] image, String contentType);
}
