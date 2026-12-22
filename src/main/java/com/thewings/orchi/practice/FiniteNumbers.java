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
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

/**
 * Validates recursively that every numeric value inside a JSON object map (including nested maps
 * and lists) is finite (neither {@code NaN} nor {@code ±Infinity}). {@code null} is deferred to
 * {@code @NotNull}.
 */
@Documented
@Constraint(validatedBy = FiniteNumbers.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface FiniteNumbers {

  /** Returns the validation error message. */
  String message() default "must contain only finite numbers";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Recursively validates that all numbers inside the JSON object are finite. */
  class Validator implements ConstraintValidator<FiniteNumbers, Map<?, ?>> {

    @Override
    public boolean isValid(Map<?, ?> value, ConstraintValidatorContext context) {
      return value == null || allNumbersFinite(value);
    }

    private static boolean allNumbersFinite(Object node) {
      if (node == null) {
        return true;
      }
      if (node instanceof Map<?, ?> map) {
        for (Object entryValue : map.values()) {
          if (!allNumbersFinite(entryValue)) {
            return false;
          }
        }
        return true;
      }
      if (node instanceof List<?> list) {
        for (Object item : list) {
          if (!allNumbersFinite(item)) {
            return false;
          }
        }
        return true;
      }
      if (node instanceof Number number) {
        return isFiniteNumber(number);
      }
      return true;
    }

    private static boolean isFiniteNumber(Number number) {
      if (number instanceof BigDecimal
          || number instanceof BigInteger
          || number instanceof Byte
          || number instanceof Short
          || number instanceof Integer
          || number instanceof Long) {
        return true;
      }
      if (number instanceof Float f) {
        return Float.isFinite(f);
      }
      return Double.isFinite(number.doubleValue());
    }
  }
}
