package com.thewings.orchi.jobs.transport;

import java.util.Objects;

/**
 * Permanent failure while building a {@code JobRequest} from stored job/source state.
 *
 * <p>Carries a machine-readable AI integration specification section 5.3 error code ({@code
 * source_not_found}, {@code invalid_source}, or {@code invalid_request}) so {@link OutboxRelay} can
 * immediately fail the job and mark the outbox row handled instead of retrying indefinitely.
 */
public class JobInputException extends RuntimeException {

  /** Spec §5.3 code: source file row or backing object is missing. */
  public static final String SOURCE_NOT_FOUND = "source_not_found";

  /** Spec §5.3 code: source content type, key, or metadata violates contract rules. */
  public static final String INVALID_SOURCE = "invalid_source";

  /** Spec §5.3 code: job type or request shape is outside contract 2 (§5.1). */
  public static final String INVALID_REQUEST = "invalid_request";

  private final String errorCode;

  /** Creates an input-construction failure carrying a spec §5.3 {@code errorCode}. */
  public JobInputException(String errorCode, String message) {
    super(Objects.requireNonNull(message, "message"));
    if (errorCode == null || errorCode.isBlank()) {
      throw new IllegalArgumentException("errorCode must not be blank");
    }
    this.errorCode = errorCode;
  }

  /** Returns the spec §5.3 error code to record on the failed {@code ProcessingJob}. */
  public String errorCode() {
    return errorCode;
  }
}
