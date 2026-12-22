package com.thewings.orchi.practice;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Result the app's analyzer recorded for one measure (and optionally one element) in a run.
 *
 * <p>Immutable once stored; there is no re-analysis. {@code basisSnapshot} and {@code
 * observationPayload} are JSON object text stored as {@code jsonb}.
 */
@Entity
@Table(name = "comprehensive_feedback")
@AttributeOverride(name = "id", column = @Column(name = "feedback_id"))
public class ComprehensiveFeedback extends UuidEntity {

  @Column(name = "run_id", nullable = false)
  private UUID runId;

  @Column(name = "measure_id", nullable = false)
  private UUID measureId;

  @Column(name = "element_id")
  private UUID elementId;

  @Column(name = "metric_type", nullable = false)
  private String metricType;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "basis_snapshot", nullable = false)
  private String basisSnapshot;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "observation_payload", nullable = false)
  private String observationPayload;

  @Enumerated(EnumType.STRING)
  @Column(name = "judgment_status", nullable = false)
  private JudgmentStatus judgmentStatus;

  @Column(name = "confidence", nullable = false)
  private double confidence;

  @Column(name = "analyzer_version", nullable = false)
  private String analyzerVersion;

  /** For JPA. */
  protected ComprehensiveFeedback() {}

  /**
   * Creates a feedback row.
   *
   * @param runId practice run
   * @param measureId evaluated measure
   * @param elementId evaluated element, or {@code null}
   * @param metricType evaluated metric, an UPPER_SNAKE string
   * @param basisSnapshot criteria at the time as JSON object text
   * @param observationPayload observation as JSON object text
   * @param judgmentStatus judgment
   * @param confidence confidence of the judgment
   * @param analyzerVersion version of the app's analyzer
   */
  public ComprehensiveFeedback(
      UUID runId,
      UUID measureId,
      UUID elementId,
      String metricType,
      String basisSnapshot,
      String observationPayload,
      JudgmentStatus judgmentStatus,
      double confidence,
      String analyzerVersion) {
    super(Ids.next());
    this.runId = Objects.requireNonNull(runId, "runId");
    this.measureId = Objects.requireNonNull(measureId, "measureId");
    this.elementId = elementId;
    this.metricType = Objects.requireNonNull(metricType, "metricType");
    this.basisSnapshot = Objects.requireNonNull(basisSnapshot, "basisSnapshot");
    this.observationPayload = Objects.requireNonNull(observationPayload, "observationPayload");
    this.judgmentStatus = Objects.requireNonNull(judgmentStatus, "judgmentStatus");
    this.confidence = confidence;
    this.analyzerVersion = Objects.requireNonNull(analyzerVersion, "analyzerVersion");
  }

  public UUID getRunId() {
    return runId;
  }

  public UUID getMeasureId() {
    return measureId;
  }

  public UUID getElementId() {
    return elementId;
  }

  public String getMetricType() {
    return metricType;
  }

  public String getBasisSnapshot() {
    return basisSnapshot;
  }

  public String getObservationPayload() {
    return observationPayload;
  }

  public JudgmentStatus getJudgmentStatus() {
    return judgmentStatus;
  }

  public double getConfidence() {
    return confidence;
  }

  public String getAnalyzerVersion() {
    return analyzerVersion;
  }
}
