package com.thewings.orci.score.title;

import com.thewings.orci.common.error.ApiErrorCode;
import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.org.access.OrgAccess;
import com.thewings.orci.score.file.UploadProperties;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Title recognition for the score upload screen (specification §5.6 제목 인식). Nothing is stored: the
 * image goes to the {@link TitleReader} and the title comes back to the app, which puts it into the
 * title field of the score it is about to create.
 */
@Service
public class ScoreTitleService {

  private final OrgAccess orgAccess;
  private final TitleReader titleReader;
  private final UploadProperties uploadProperties;

  ScoreTitleService(
      OrgAccess orgAccess, TitleReader titleReader, UploadProperties uploadProperties) {
    this.orgAccess = orgAccess;
    this.titleReader = titleReader;
    this.uploadProperties = uploadProperties;
  }

  /**
   * Reads the title of a score image ({@code MANAGER(g)}, the permission of creating a score).
   *
   * <p>The permission is checked before the body is read, and the body is read only up to the image
   * upload limit. No transaction is open while the AI server is called.
   *
   * @param callerId the requester
   * @param groupId the group the score will belong to
   * @param body the request body, one image
   * @param declaredLength the {@code Content-Length} of the request, or a negative number when
   *     unknown
   * @param contentType {@code image/jpeg} or {@code image/png}
   * @return the title on one line, or a response without a title when none was read
   * @throws DomainException {@code 403} or {@code 404} by the group, {@code 413} when the body is
   *     larger than the image upload limit, {@code 400 INVALID_IMAGE} for an empty body, and the
   *     rejections of {@link TitleReader#read}
   * @throws IOException when the body cannot be read
   */
  public ScoreTitleRecognitionResponse recognize(
      UUID callerId, UUID groupId, InputStream body, long declaredLength, String contentType)
      throws IOException {
    orgAccess.requireManager(callerId, groupId);
    byte[] image = readImage(body, declaredLength);
    String title =
        titleReader
            .read(image, contentType)
            .map(ScoreTitleService::onOneLine)
            .filter(text -> !text.isEmpty())
            .orElse(null);
    return new ScoreTitleRecognitionResponse(title);
  }

  private byte[] readImage(InputStream body, long declaredLength) throws IOException {
    long limit = uploadProperties.maxBytes().toBytes();
    if (declaredLength > limit) {
      throw new DomainException(HttpProblem.CONTENT_TOO_LARGE);
    }
    // One byte past the limit tells a body of exactly the limit from a larger one.
    byte[] image = body.readNBytes(Math.toIntExact(Math.min(limit + 1, Integer.MAX_VALUE)));
    if (image.length > limit) {
      throw new DomainException(HttpProblem.CONTENT_TOO_LARGE);
    }
    if (image.length == 0) {
      throw new DomainException(ApiErrorCode.INVALID_IMAGE);
    }
    return image;
  }

  /** Joins the lines of a title with one space each. */
  private static String onOneLine(String title) {
    return title.strip().replaceAll("\\s+", " ");
  }
}
