package com.thewings.orci.notation.annotation;

import com.thewings.orci.notation.AnnotationVisibility;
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
 * Validates that an {@link AnnotationVisibility} is {@link AnnotationVisibility#PRIVATE}. {@code
 * null} is deferred to {@code @NotNull}.
 */
@Documented
@Constraint(validatedBy = PrivateOnly.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface PrivateOnly {

  /** Returns the validation error message. */
  String message() default "must be PRIVATE";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Accepts {@code null} or {@link AnnotationVisibility#PRIVATE}. */
  class Validator implements ConstraintValidator<PrivateOnly, AnnotationVisibility> {

    @Override
    public boolean isValid(AnnotationVisibility value, ConstraintValidatorContext context) {
      return value == null || value == AnnotationVisibility.PRIVATE;
    }
  }
}
