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

/**
 * Validates that {@link PracticeStatsParams#from()} is not after {@link PracticeStatsParams#to()}.
 */
@Documented
@Constraint(validatedBy = ValidPracticeStatsRange.Validator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidPracticeStatsRange {

  /** Returns the validation error message. */
  String message() default "from must not be after to";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Accepts null dates (deferred to {@code @NotNull}) or {@code from <= to}. */
  class Validator implements ConstraintValidator<ValidPracticeStatsRange, PracticeStatsParams> {

    @Override
    public boolean isValid(PracticeStatsParams value, ConstraintValidatorContext context) {
      if (value == null
          || value.from() == null
          || value.to() == null
          || !value.from().isAfter(value.to())) {
        return true;
      }
      context.disableDefaultConstraintViolation();
      context
          .buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
          .addPropertyNode("from")
          .addConstraintViolation();
      return false;
    }
  }
}
