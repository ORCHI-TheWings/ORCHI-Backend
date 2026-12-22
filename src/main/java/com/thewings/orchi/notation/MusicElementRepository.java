package com.thewings.orchi.notation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Musical elements inside measures. */
public interface MusicElementRepository extends JpaRepository<MusicElement, UUID> {

  /** Returns the owning version ID of {@code elementId}, or empty when no element has this ID. */
  @Query(
      "select m.versionId from MusicElement e, Measure m "
          + "where e.measureId = m.id and e.id = :elementId")
  Optional<UUID> findVersionIdById(UUID elementId);

  /**
   * Returns all elements belonging to measures of {@code versionId}, ordered by measure play order
   * and beat offset.
   */
  @Query(
      "select e from MusicElement e, Measure m "
          + "where e.measureId = m.id and m.versionId = :versionId "
          + "order by m.playOrder asc, m.scorePartId asc, m.id asc, e.beatOffset asc, e.id asc")
  List<MusicElement> findByVersionId(UUID versionId);

  /**
   * Returns all elements belonging to measures of {@code versionId} and {@code scorePartId},
   * ordered by measure play order and beat offset.
   */
  @Query(
      "select e from MusicElement e, Measure m "
          + "where e.measureId = m.id "
          + "and m.versionId = :versionId "
          + "and m.scorePartId = :scorePartId "
          + "order by m.playOrder asc, m.id asc, e.beatOffset asc, e.id asc")
  List<MusicElement> findByVersionIdAndScorePartId(UUID versionId, UUID scorePartId);

  /** Returns the number of elements in {@code versionId} with the given {@code status}. */
  @Query(
      "select count(e) from MusicElement e, Measure m "
          + "where e.measureId = m.id "
          + "and m.versionId = :versionId "
          + "and e.recognitionStatus = :status")
  long countByVersionIdAndRecognitionStatus(UUID versionId, RecognitionStatus status);
}
