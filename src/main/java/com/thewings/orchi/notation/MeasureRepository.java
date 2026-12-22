package com.thewings.orchi.notation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Measures of score versions. */
public interface MeasureRepository extends JpaRepository<Measure, UUID> {

  /** Returns the owning version ID of {@code measureId}, or empty when no measure has this ID. */
  @Query("select m.versionId from Measure m where m.id = :measureId")
  Optional<UUID> findVersionIdById(UUID measureId);

  /** Returns all measures of {@code versionId}, ordered by play order, part and ID. */
  List<Measure> findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(UUID versionId);

  /** Returns all measures of {@code versionId} for {@code scorePartId}, ordered by play order. */
  List<Measure> findByVersionIdAndScorePartIdOrderByPlayOrderAscIdAsc(
      UUID versionId, UUID scorePartId);

  /** Returns the number of measures belonging to {@code versionId}. */
  long countByVersionId(UUID versionId);
}
