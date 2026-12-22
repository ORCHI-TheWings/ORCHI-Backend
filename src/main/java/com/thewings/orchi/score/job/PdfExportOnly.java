package com.thewings.orchi.score.job;

import com.thewings.orchi.jobs.JobType;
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
 * Validates that a {@link JobType} is {@link JobType#PDF_EXPORT}. {@code null} is deferred to
 * {@code @NotNull}.
 */
@Documented
@Constraint(validatedBy = PdfExportOnly.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface PdfExportOnly {

  /** Returns the validation error message. */
  String message() default "must be PDF_EXPORT";

  /** Returns the validation groups. */
  Class<?>[] groups() default {};

  /** Returns the payload. */
  Class<? extends Payload>[] payload() default {};

  /** Accepts {@code null} or {@link JobType#PDF_EXPORT}. */
  class Validator implements ConstraintValidator<PdfExportOnly, JobType> {

    @Override
    public boolean isValid(JobType value, ConstraintValidatorContext context) {
      return value == null || value == JobType.PDF_EXPORT;
    }
  }
}
