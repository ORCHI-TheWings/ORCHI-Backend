package com.thewings.orci.common.error;

import java.net.URI;
import org.springframework.http.HttpStatus;

/**
 * Rejections that the HTTP status alone describes: no {@code code} member, problem type {@code
 * about:blank} (RFC 9457, section 4.2.1).
 *
 * <p>Services throw {@code new DomainException(HttpProblem.FORBIDDEN)} when the caller lacks the
 * permission of an operation and {@code new DomainException(HttpProblem.NOT_FOUND)} when the target
 * does not exist or is outside what the caller may see.
 */
public enum HttpProblem implements ProblemCode {
  /** No valid access token. */
  UNAUTHORIZED(HttpStatus.UNAUTHORIZED),
  /** The caller lacks the permission of the operation. */
  FORBIDDEN(HttpStatus.FORBIDDEN),
  /** The target does not exist or is outside what the caller may see. */
  NOT_FOUND(HttpStatus.NOT_FOUND),
  /** The request body is larger than the operation accepts. */
  CONTENT_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE);

  private static final URI ABOUT_BLANK = URI.create("about:blank");

  private final HttpStatus status;

  HttpProblem(HttpStatus status) {
    this.status = status;
  }

  @Override
  public HttpStatus status() {
    return status;
  }

  @Override
  public String title() {
    return status.getReasonPhrase();
  }

  @Override
  public URI type() {
    return ABOUT_BLANK;
  }

  @Override
  public String code() {
    return null;
  }
}
