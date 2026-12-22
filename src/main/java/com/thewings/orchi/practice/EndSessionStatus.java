package com.thewings.orchi.practice;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Validates that a {@link SessionStatus} is a closing status ({@link SessionStatus#ENDED} or {@link
 * SessionStatus#ABORTED}). {@code null} is deferred to {@code @NotNull}.
 */
@Documented
@Constraint(validatedBy = EndSessionStatus.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface EndSessionStatus {

  /** Returns the validation error message. */
  String message() default "must be ENDED or ABORTED";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Accepts {@code null}, {@code ENDED} or {@code ABORTED}. */
  class Validator implements ConstraintValidator<EndSessionStatus, SessionStatus> {

    @Override
    public boolean isValid(SessionStatus value, ConstraintValidatorContext context) {
      return value == null || value == SessionStatus.ENDED || value == SessionStatus.ABORTED;
    }
  }
}
