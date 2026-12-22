package com.thewings.orchi.common.error;

import java.net.URI;
import org.springframework.http.HttpStatus;

/**
 * Reason for rejecting a request, rendered as an RFC 9457 problem ({@code
 * application/problem+json}).
 *
 * <p>Domain reasons ({@link ApiErrorCode}) have a {@link #code()} that the response carries in the
 * {@code code} extension member. Plain HTTP failures ({@link HttpProblem}) have no code: the HTTP
 * status alone identifies them.
 */
public interface ProblemCode {

  /** Returns the HTTP status of the response. */
  HttpStatus status();

  /** Returns the short, human-readable summary of the problem type. */
  String title();

  /** Returns the problem type URI, the {@code type} member of the response. */
  URI type();

  /**
   * Returns the value of the {@code code} extension member.
   *
   * @return the code, or {@code null} when the response has no {@code code} member
   */
  String code();
}
