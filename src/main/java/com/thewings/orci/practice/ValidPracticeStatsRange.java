package com.thewings.orci.practice;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Validates that {@link PracticeStatsParams} dates stay within safe ISO-8601 calendar bounds
 * ({@code 0001-01-01}..{@code 9999-12-31}), satisfy {@code from <= to}, and cover at most {@value
 * #MAX_RANGE_DAYS} inclusive days.
 */
@Documented
@Constraint(validatedBy = ValidPracticeStatsRange.Validator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidPracticeStatsRange {

  /** Maximum allowed inclusive number of calendar days in one stats query (one leap year). */
  int MAX_RANGE_DAYS = 366;

  /** Earliest accepted calendar date. */
  LocalDate MIN_DATE = LocalDate.of(1, 1, 1);

  /** Latest accepted calendar date. */
  LocalDate MAX_DATE = LocalDate.of(9999, 12, 31);

  /** Returns the default validation error message. */
  String message() default "invalid practice stats date range";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /**
   * Validates bounds, ordering and maximum span of {@link PracticeStatsParams}. Null dates are
   * deferred to {@code @NotNull}.
   */
  class Validator implements ConstraintValidator<ValidPracticeStatsRange, PracticeStatsParams> {

    @Override
    public boolean isValid(PracticeStatsParams value, ConstraintValidatorContext context) {
      if (value == null || value.from() == null || value.to() == null) {
        return true;
      }
      LocalDate from = value.from();
      LocalDate to = value.to();
      boolean valid = true;

      if (isOutOfBounds(from)) {
        addViolation(context, "from", "from must be between 0001-01-01 and 9999-12-31");
        valid = false;
      }
      if (isOutOfBounds(to)) {
        addViolation(context, "to", "to must be between 0001-01-01 and 9999-12-31");
        valid = false;
      }
      if (!valid) {
        return false;
      }
      if (from.isAfter(to)) {
        addViolation(context, "from", "from must not be after to");
        return false;
      }
      if (ChronoUnit.DAYS.between(from, to) >= MAX_RANGE_DAYS) {
        addViolation(context, "to", "date range must not exceed " + MAX_RANGE_DAYS + " days");
        return false;
      }
      return true;
    }

    private static boolean isOutOfBounds(LocalDate date) {
      return date.isBefore(MIN_DATE) || date.isAfter(MAX_DATE);
    }

    private static void addViolation(
        ConstraintValidatorContext context, String field, String message) {
      context.disableDefaultConstraintViolation();
      context
          .buildConstraintViolationWithTemplate(message)
          .addPropertyNode(field)
          .addConstraintViolation();
    }
  }
}
