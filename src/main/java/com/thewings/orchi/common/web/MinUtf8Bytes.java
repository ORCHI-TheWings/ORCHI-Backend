package com.thewings.orchi.common.web;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

/**
 * The UTF-8 encoding of the value is at least {@link #value()} bytes. {@code null} is valid.
 *
 * <p>The JWT secret uses it with 32 bytes, the smallest key HS256 accepts.
 */
@Documented
@Constraint(validatedBy = MinUtf8Bytes.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface MinUtf8Bytes {

  /** Returns the minimum number of bytes. */
  int value();

  /** Returns the error message. */
  String message() default "must be at least {value} bytes in UTF-8";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Counts the UTF-8 bytes of the value. */
  class Validator implements ConstraintValidator<MinUtf8Bytes, String> {

    private int min;

    @Override
    public void initialize(MinUtf8Bytes annotation) {
      min = annotation.value();
    }

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
      return value == null || value.getBytes(StandardCharsets.UTF_8).length >= min;
    }
  }
}
