package com.thewings.orchi.practice;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Summary of a practice session, at most one per session.
 *
 * <p>Created inside the transaction that ends the session, so a stored report is always complete.
 * The three payloads are JSON object text stored as {@code jsonb}.
 */
@Entity
@Table(name = "practice_report")
@AttributeOverride(name = "id", column = @Column(name = "report_id"))
public class PracticeReport extends UuidEntity {

  @Column(name = "session_id", nullable = false)
  private UUID sessionId;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "coverage_payload", nullable = false)
  private String coveragePayload;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "summary_payload", nullable = false)
  private String summaryPayload;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "problem_ranges", nullable = false)
  private String problemRanges;

  /** For JPA. */
  protected PracticeReport() {}

  /**
   * Creates a report.
   *
   * @param sessionId summarized session
   * @param coveragePayload evaluated and unevaluated ranges as JSON object text
   * @param summaryPayload per-metric summary as JSON object text
   * @param problemRanges ranges to practise again as JSON object text
   */
  public PracticeReport(
      UUID sessionId, String coveragePayload, String summaryPayload, String problemRanges) {
    super(Ids.next());
    this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
    this.coveragePayload = Objects.requireNonNull(coveragePayload, "coveragePayload");
    this.summaryPayload = Objects.requireNonNull(summaryPayload, "summaryPayload");
    this.problemRanges = Objects.requireNonNull(problemRanges, "problemRanges");
  }

  public UUID getSessionId() {
    return sessionId;
  }

  public String getCoveragePayload() {
    return coveragePayload;
  }

  public String getSummaryPayload() {
    return summaryPayload;
  }

  public String getProblemRanges() {
    return problemRanges;
  }
}
