package com.thewings.orchi.practice;

import com.thewings.orchi.common.id.UuidV7;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.UUID;

/**
 * Validates that a {@link UUID} is a version 7 UUID with the RFC 9562 variant. {@code null} is
 * deferred to {@code @NotNull}.
 */
@Documented
@Constraint(validatedBy = UuidV7Id.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface UuidV7Id {

  /** Returns the validation error message. */
  String message() default "must be a UUIDv7";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Accepts {@code null} or a valid UUIDv7. */
  class Validator implements ConstraintValidator<UuidV7Id, UUID> {

    @Override
    public boolean isValid(UUID value, ConstraintValidatorContext context) {
      return value == null || UuidV7.isV7(value);
    }
  }
}
