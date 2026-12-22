package com.thewings.orchi.common.page;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * Query parameters {@code page} and {@code size} of every paginated list.
 *
 * <p>A controller takes them as one argument, {@code @Valid @ParameterObject PageParams paging},
 * and the service reads them with {@link #toPageable}. An omitted parameter takes its default. A
 * value outside {@code 0..}{@value #MAX_PAGE} for {@code page} or {@code 1..}{@value #MAX_SIZE} for
 * {@code size}, or a value that is not a number, is a {@code 400} problem with an {@code errors}
 * entry for the parameter. The bounds keep the row offset {@code page * size} within the {@code
 * int} range that JPA accepts.
 *
 * @param page zero-based page number; {@value #DEFAULT_PAGE} when omitted
 * @param size page size; {@value #DEFAULT_SIZE} when omitted
 */
public record PageParams(
    @Schema(description = "0부터 시작하는 페이지 번호", defaultValue = "0")
        @PositiveOrZero
        @Max(PageParams.MAX_PAGE)
        Integer page,
    @Schema(description = "페이지 크기", defaultValue = "20") @Positive @Max(PageParams.MAX_SIZE)
        Integer size) {

  /** Default of {@code page}. */
  public static final int DEFAULT_PAGE = 0;

  /** Default of {@code size}. */
  public static final int DEFAULT_SIZE = 20;

  /** Largest {@code size}. The specification sets no maximum; this application chose it. */
  public static final int MAX_SIZE = 100;

  /** Largest {@code page}: with {@link #MAX_SIZE}, the offset still fits in an {@code int}. */
  public static final int MAX_PAGE = Integer.MAX_VALUE / MAX_SIZE;

  /** Applies the defaults to omitted parameters. */
  public PageParams {
    page = page == null ? DEFAULT_PAGE : page;
    size = size == null ? DEFAULT_SIZE : size;
  }

  /**
   * Returns the page request of these parameters, after they were validated.
   *
   * @param sort the order of the list; it must be total so that pages do not overlap
   */
  public Pageable toPageable(Sort sort) {
    return PageRequest.of(page, size, sort);
  }
}
