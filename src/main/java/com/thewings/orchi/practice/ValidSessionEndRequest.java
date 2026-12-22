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
 * Validates that {@link PracticeSessionEndRequest#endedAt()} is present whenever {@link
 * PracticeSessionEndRequest#status()} is {@link SessionStatus#ENDED}.
 */
@Documented
@Constraint(validatedBy = ValidSessionEndRequest.Validator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidSessionEndRequest {

  /** Returns the validation error message. */
  String message() default "endedAt is required when status is ENDED";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Rejects {@code ENDED} requests whose {@code endedAt} is {@code null}. */
  class Validator
      implements ConstraintValidator<ValidSessionEndRequest, PracticeSessionEndRequest> {

    @Override
    public boolean isValid(PracticeSessionEndRequest value, ConstraintValidatorContext context) {
      if (value == null || value.status() != SessionStatus.ENDED || value.endedAt() != null) {
        return true;
      }
      context.disableDefaultConstraintViolation();
      context
          .buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
          .addPropertyNode("endedAt")
          .addConstraintViolation();
      return false;
    }
  }
}
