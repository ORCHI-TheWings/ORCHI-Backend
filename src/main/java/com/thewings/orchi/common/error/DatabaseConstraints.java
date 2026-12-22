package com.thewings.orchi.common.error;

import java.util.Locale;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Identifies which database constraint a failed write violated.
 *
 * <p>A unique index can still be violated after a service checked for a duplicate, when two
 * requests race. Services catch the {@link DataIntegrityViolationException} of the write and use
 * {@link #violated} to turn a violation of the index they checked into the same {@link
 * DomainException} as the check.
 */
public final class DatabaseConstraints {

  private DatabaseConstraints() {}

  /**
   * Reports whether {@code exception} was caused by a violation of {@code constraintName}.
   *
   * @param exception the exception of the failed write
   * @param constraintName the constraint or unique index name, as in the migrations
   */
  public static boolean violated(DataIntegrityViolationException exception, String constraintName) {
    String name = constraintName.toLowerCase(Locale.ROOT);
    for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
      if (cause instanceof ConstraintViolationException violation
          && name.equalsIgnoreCase(violation.getConstraintName())) {
        return true;
      }
      String message = cause.getMessage();
      if (message != null && message.toLowerCase(Locale.ROOT).contains('"' + name + '"')) {
        return true;
      }
    }
    return false;
  }
}
