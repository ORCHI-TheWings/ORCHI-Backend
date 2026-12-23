package com.thewings.orci.notation.editing;

import com.thewings.orci.notation.editing.ScoreEditSaveRequest.MusicElementCorrection;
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
 * Validates that a {@link MusicElementCorrection} carries at least one non-null field to change.
 */
@Documented
@Constraint(validatedBy = AnyCorrectedField.Validator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface AnyCorrectedField {

  /** Returns the validation error message. */
  String message() default "at least one of valuePayload, beatOffset or duration must be provided";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Rejects corrections whose editable fields are all {@code null}. */
  class Validator implements ConstraintValidator<AnyCorrectedField, MusicElementCorrection> {

    @Override
    public boolean isValid(MusicElementCorrection value, ConstraintValidatorContext context) {
      if (value == null
          || value.valuePayload() != null
          || value.beatOffset() != null
          || value.duration() != null) {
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
