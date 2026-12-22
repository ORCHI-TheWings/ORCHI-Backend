package com.thewings.orchi.practice;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One finished run within a practice session. Runs are immutable once stored.
 *
 * <p>{@code (sessionId, runNumber)} is unique; {@code requestFingerprint} identifies the creating
 * request body for idempotent retries. {@code rangeSnapshot} is JSON object text stored as {@code
 * jsonb}.
 */
@Entity
@Table(name = "practice_run")
@AttributeOverride(name = "id", column = @Column(name = "run_id"))
public class PracticeRun extends UuidEntity {

  @Column(name = "session_id", nullable = false)
  private UUID sessionId;

  @Column(name = "run_number", nullable = false)
  private int runNumber;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "range_snapshot", nullable = false)
  private String rangeSnapshot;

  @Column(name = "started_at", nullable = false)
  private Instant startedAt;

  @Column(name = "ended_at", nullable = false)
  private Instant endedAt;

  @Column(name = "request_fingerprint", nullable = false)
  private String requestFingerprint;

  /** For JPA. */
  protected PracticeRun() {}

  /**
   * Creates a run.
   *
   * @param sessionId practice session
   * @param runNumber run number within the session
   * @param rangeSnapshot range actually played as JSON object text
   * @param startedAt start time sent by the app
   * @param endedAt end time sent by the app
   * @param requestFingerprint fingerprint of the creating request body
   */
  public PracticeRun(
      UUID sessionId,
      int runNumber,
      String rangeSnapshot,
      Instant startedAt,
      Instant endedAt,
      String requestFingerprint) {
    super(Ids.next());
    this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
    this.runNumber = runNumber;
    this.rangeSnapshot = Objects.requireNonNull(rangeSnapshot, "rangeSnapshot");
    this.startedAt = Objects.requireNonNull(startedAt, "startedAt");
    this.endedAt = Objects.requireNonNull(endedAt, "endedAt");
    this.requestFingerprint = Objects.requireNonNull(requestFingerprint, "requestFingerprint");
  }

  public UUID getSessionId() {
    return sessionId;
  }

  public int getRunNumber() {
    return runNumber;
  }

  public String getRangeSnapshot() {
    return rangeSnapshot;
  }

  public Instant getStartedAt() {
    return startedAt;
  }

  public Instant getEndedAt() {
    return endedAt;
  }

  public String getRequestFingerprint() {
    return requestFingerprint;
  }
}
