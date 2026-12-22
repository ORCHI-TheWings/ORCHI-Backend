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
 * Validates that an {@link ElementType} is {@link ElementType#SYMBOL}. {@code null} is deferred to
 * {@code @NotNull}.
 */
@Documented
@Constraint(validatedBy = SymbolOnly.Validator.class)
@Target({
  java.lang.annotation.ElementType.FIELD,
  java.lang.annotation.ElementType.PARAMETER,
  java.lang.annotation.ElementType.RECORD_COMPONENT
})
@Retention(RetentionPolicy.RUNTIME)
public @interface SymbolOnly {

  /** Returns the validation error message. */
  String message() default "must be SYMBOL";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Accepts {@code null} or {@link ElementType#SYMBOL}. */
  class Validator implements ConstraintValidator<SymbolOnly, ElementType> {

    @Override
    public boolean isValid(ElementType value, ConstraintValidatorContext context) {
      return value == null || value == ElementType.SYMBOL;
    }
  }
}
