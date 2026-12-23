package com.thewings.orci.notation.editing;

import com.thewings.orci.score.VersionStatus;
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
 * Validates that a {@link VersionStatus} is one from which edits can be saved ({@link
 * VersionStatus#DRAFT} or {@link VersionStatus#ACTIVE}). {@code null} is deferred to
 * {@code @NotNull}.
 */
@Documented
@Constraint(validatedBy = EditableBaseStatus.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface EditableBaseStatus {

  /** Returns the validation error message. */
  String message() default "must be DRAFT or ACTIVE";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Accepts {@code null}, {@code DRAFT} or {@code ACTIVE}. */
  class Validator implements ConstraintValidator<EditableBaseStatus, VersionStatus> {

    @Override
    public boolean isValid(VersionStatus value, ConstraintValidatorContext context) {
      return value == null || value == VersionStatus.DRAFT || value == VersionStatus.ACTIVE;
    }
  }
}
