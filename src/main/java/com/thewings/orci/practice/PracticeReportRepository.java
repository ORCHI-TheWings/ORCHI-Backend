package com.thewings.orci.practice;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Practice reports, at most one per session. */
public interface PracticeReportRepository extends JpaRepository<PracticeReport, UUID> {

  /** Returns the report of {@code sessionId}, if one was generated. */
  Optional<PracticeReport> findBySessionId(UUID sessionId);

  /**
   * Returns lightweight summary projections of the reports of {@code sessionIds}, avoiding loading
   * the {@code coverage_payload} column. Sessions without a report have no row.
   */
  @Query(
      "select new com.thewings.orci.practice.PracticeReportSummaryRow("
          + "r.sessionId, r.summaryPayload, r.problemRanges) "
          + "from PracticeReport r "
          + "where r.sessionId in :sessionIds")
  List<PracticeReportSummaryRow> findSummariesBySessionIdIn(Collection<UUID> sessionIds);
}
