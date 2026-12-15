package com.thewings.orci.common.page;

/**
 * Query parameters of a paginated list: {@code page} (zero-based, default {@value #DEFAULT_PAGE})
 * and {@code size} (at least 1, default {@value #DEFAULT_SIZE}).
 *
 * <p>Controllers use these constants as the {@code defaultValue} of the two request parameters and
 * constrain them with {@code PositiveOrZero} and {@code Positive}, so that an out-of-range value is
 * a {@code 400}.
 */
public final class PageParams {

  /** Default of the {@code page} query parameter. */
  public static final String DEFAULT_PAGE = "0";

  /** Default of the {@code size} query parameter. */
  public static final String DEFAULT_SIZE = "20";

  private PageParams() {}
}
