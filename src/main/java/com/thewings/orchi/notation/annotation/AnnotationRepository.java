package com.thewings.orchi.notation.annotation;

import com.thewings.orchi.notation.Annotation;
import com.thewings.orchi.notation.AnnotationVisibility;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Annotations on score versions. */
public interface AnnotationRepository extends JpaRepository<Annotation, UUID> {

  /**
   * Returns the owning version ID of {@code annotationId}, or empty when no annotation has this ID.
   */
  @Query("select a.versionId from Annotation a where a.id = :annotationId")
  Optional<UUID> findVersionIdById(UUID annotationId);

  /**
   * Returns all {@code SHARED} annotations of {@code versionId} together with {@code callerId}'s
   * own {@code PRIVATE} annotations, ordered oldest first.
   */
  @Query(
      "select a from Annotation a"
          + " where a.versionId = :versionId"
          + "   and (a.visibility = com.thewings.orchi.notation.AnnotationVisibility.SHARED"
          + "        or (a.visibility = com.thewings.orchi.notation.AnnotationVisibility.PRIVATE"
          + "            and a.authorId = :callerId))"
          + " order by a.id asc")
  List<Annotation> findVisibleByVersionId(UUID versionId, UUID callerId);

  /** Returns all annotations of {@code versionId} with the given {@code visibility}. */
  List<Annotation> findByVersionIdAndVisibilityOrderByIdAsc(
      UUID versionId, AnnotationVisibility visibility);

  /** Returns all annotations of {@code versionId}, ordered oldest first. */
  List<Annotation> findByVersionIdOrderByIdAsc(UUID versionId);
}
