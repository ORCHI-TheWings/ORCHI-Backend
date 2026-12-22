package com.thewings.orchi.notation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Validates that a {@link MusicElementUpdateRequest} carries at least one non-null field to update.
 */
@Documented
@Constraint(validatedBy = NonEmptyCorrection.Validator.class)
@Target(java.lang.annotation.ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface NonEmptyCorrection {

  /** Returns the validation error message. */
  String message() default "at least one of valuePayload, beatOffset or duration must be provided";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Rejects update requests whose editable fields are all {@code null}. */
  class Validator implements ConstraintValidator<NonEmptyCorrection, MusicElementUpdateRequest> {

    @Override
    public boolean isValid(MusicElementUpdateRequest value, ConstraintValidatorContext context) {
      if (value == null || value.hasAnyField()) {
        return true;
      }
      context.disableDefaultConstraintViolation();
      context
          .buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
          .addPropertyNode("valuePayload")
          .addConstraintViolation();
      return false;
    }
  }
}
