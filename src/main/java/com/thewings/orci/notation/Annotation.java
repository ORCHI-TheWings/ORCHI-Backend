package com.thewings.orci.notation;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.id.UuidEntity;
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
 * Visual annotation on a score version.
 *
 * <p>{@code SHARED} annotations are added and deleted by managers when they save score edits;
 * {@code PRIVATE} ones are written by anyone on the active version, visible only to their author.
 * {@code detached} marks a private annotation carried over on publish without a matching measure.
 * {@code sourcePosition} and {@code contentPayload} are JSON object text stored as {@code jsonb}.
 */
@Entity
@Table(name = "annotation")
@AttributeOverride(name = "id", column = @Column(name = "annotation_id"))
public class Annotation extends UuidEntity {

  @Column(name = "version_id", nullable = false)
  private UUID versionId;

  @Column(name = "author_id")
  private UUID authorId;

  @Column(name = "measure_id")
  private UUID measureId;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "source_position", nullable = false)
  private String sourcePosition;

  @Enumerated(EnumType.STRING)
  @Column(name = "annotation_type", nullable = false)
  private AnnotationType annotationType;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "content_payload", nullable = false)
  private String contentPayload;

  @Enumerated(EnumType.STRING)
  @Column(name = "visibility", nullable = false)
  private AnnotationVisibility visibility;

  @Column(name = "detached", nullable = false)
  private boolean detached;

  /** For JPA. */
  protected Annotation() {}

  /**
   * Creates an attached annotation.
   *
   * @param versionId score version
   * @param authorId author, or {@code null}
   * @param measureId linked measure of the same version, or {@code null}
   * @param sourcePosition file, page and coordinates as JSON object text
   * @param annotationType kind of annotation
   * @param contentPayload text, stroke or marking data as JSON object text
   * @param visibility who sees the annotation
   */
  public Annotation(
      UUID versionId,
      UUID authorId,
      UUID measureId,
      String sourcePosition,
      AnnotationType annotationType,
      String contentPayload,
      AnnotationVisibility visibility) {
    super(Ids.next());
    this.versionId = Objects.requireNonNull(versionId, "versionId");
    this.authorId = authorId;
    this.measureId = measureId;
    this.sourcePosition = Objects.requireNonNull(sourcePosition, "sourcePosition");
    this.annotationType = Objects.requireNonNull(annotationType, "annotationType");
    this.contentPayload = Objects.requireNonNull(contentPayload, "contentPayload");
    this.visibility = Objects.requireNonNull(visibility, "visibility");
    this.detached = false;
  }

  public UUID getVersionId() {
    return versionId;
  }

  public UUID getAuthorId() {
    return authorId;
  }

  public UUID getMeasureId() {
    return measureId;
  }

  public String getSourcePosition() {
    return sourcePosition;
  }

  public AnnotationType getAnnotationType() {
    return annotationType;
  }

  public String getContentPayload() {
    return contentPayload;
  }

  public AnnotationVisibility getVisibility() {
    return visibility;
  }

  public boolean isDetached() {
    return detached;
  }

  /** Reports whether this annotation is shared with every viewer of its version. */
  public boolean isShared() {
    return visibility == AnnotationVisibility.SHARED;
  }

  /** Reports whether this annotation is private to its author. */
  public boolean isPrivate() {
    return visibility == AnnotationVisibility.PRIVATE;
  }

  /** Reports whether {@code userId} is the author of this annotation. */
  public boolean isAuthoredBy(UUID userId) {
    return userId != null && userId.equals(authorId);
  }

  /**
   * Updates the linked measure of this annotation, or {@code null} to unlink it. Attaching a
   * non-null measure clears {@code detached} so an attached annotation is never detached.
   */
  public void changeMeasure(UUID measureId) {
    this.measureId = measureId;
    if (measureId != null) {
      this.detached = false;
    }
  }

  /** Updates the serialized JSON source position of this annotation. */
  public void updateSourcePosition(String sourcePosition) {
    this.sourcePosition = Objects.requireNonNull(sourcePosition, "sourcePosition");
  }

  /** Updates the serialized JSON content payload of this annotation. */
  public void updateContentPayload(String contentPayload) {
    this.contentPayload = Objects.requireNonNull(contentPayload, "contentPayload");
  }

  /** Marks this annotation as no longer detached after the user confirms keeping it. */
  public void clearDetached() {
    this.detached = false;
  }

  /**
   * Creates a new copy of this annotation carried over to {@code targetVersionId}.
   *
   * @param targetVersionId version that replaces this annotation's version
   * @param targetMeasureId matched measure in {@code targetVersionId}, or {@code null}
   * @param detached {@code true} when no matching measure existed in {@code targetVersionId}
   * @return a new annotation belonging to {@code targetVersionId}
   * @throws IllegalArgumentException if {@code detached} is {@code true} while {@code
   *     targetMeasureId} is non-null
   */
  public Annotation carryOverTo(UUID targetVersionId, UUID targetMeasureId, boolean detached) {
    if (detached && targetMeasureId != null) {
      throw new IllegalArgumentException("detached annotation must not reference a measure");
    }
    Annotation copy =
        new Annotation(
            targetVersionId,
            this.authorId,
            targetMeasureId,
            this.sourcePosition,
            this.annotationType,
            this.contentPayload,
            this.visibility);
    copy.detached = detached;
    return copy;
  }
}
