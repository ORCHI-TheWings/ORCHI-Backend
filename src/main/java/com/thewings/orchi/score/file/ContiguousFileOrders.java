package com.thewings.orchi.score.file;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;

/**
 * Validates that a non-empty list of file items has {@code fileOrder} values forming the exact
 * contiguous range {@code 0..n-1} with no duplicates. Null or empty lists and items with null
 * {@code fileOrder} are deferred to {@code @NotEmpty} and {@code @NotNull}.
 */
@Documented
@Constraint(validatedBy = ContiguousFileOrders.Validator.class)
@Target({ElementType.PARAMETER, ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface ContiguousFileOrders {

  /** Returns the validation error message. */
  String message() default "fileOrder values must be contiguous from 0 to n-1 without duplicates";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Checks that the items' {@code fileOrder} values cover {@code 0..n-1} without gaps or dups. */
  class Validator
      implements ConstraintValidator<ContiguousFileOrders, List<? extends OrderedFileItem>> {

    @Override
    public boolean isValid(
        List<? extends OrderedFileItem> items, ConstraintValidatorContext context) {
      if (items == null || items.isEmpty()) {
        return true;
      }
      int size = items.size();
      boolean[] seen = new boolean[size];
      for (OrderedFileItem item : items) {
        if (item == null || item.fileOrder() == null) {
          return true;
        }
        int order = item.fileOrder();
        if (order < 0 || order >= size || seen[order]) {
          return false;
        }
        seen[order] = true;
      }
      return true;
    }
  }
}
