package com.thewings.orchi.practice;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.List;

/**
 * Schema {@code PracticeStats}: credited practice time aggregated over a date range in {@code
 * User.timezone}.
 *
 * @param totalSeconds total credited practice seconds within the range
 * @param daily daily credited practice seconds, ordered by {@code date} ascending
 */
@Schema(name = "PracticeStats")
public record PracticeStatsResponse(long totalSeconds, List<DailyEntry> daily) {

  /**
   * One day's credited practice seconds.
   *
   * @param date calendar date in {@code User.timezone}
   * @param seconds credited practice seconds attributed to this start date
   */
  public record DailyEntry(LocalDate date, long seconds) {}
}
