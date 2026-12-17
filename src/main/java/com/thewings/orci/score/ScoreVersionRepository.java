package com.thewings.orci.score;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Score versions. */
public interface ScoreVersionRepository extends JpaRepository<ScoreVersion, UUID> {

  /** Returns the score ID of {@code versionId}, or empty when no version has this ID. */
  @Query("select v.scoreId from ScoreVersion v where v.id = :versionId")
  Optional<UUID> findScoreIdById(UUID versionId);

  /** Returns a page of versions of {@code scoreId}. */
  Page<ScoreVersion> findByScoreId(UUID scoreId, Pageable pageable);

  /** Returns the version of {@code scoreId} with {@code status}, at most one for DRAFT/ACTIVE. */
  Optional<ScoreVersion> findByScoreIdAndVersionStatus(UUID scoreId, VersionStatus status);

  /** Reports whether {@code scoreId} has any version whose status is not {@code status}. */
  boolean existsByScoreIdAndVersionStatusNot(UUID scoreId, VersionStatus status);

  /** Returns all versions belonging to any of {@code scoreIds}. */
  List<ScoreVersion> findByScoreIdIn(Collection<UUID> scoreIds);

  /** Returns versions belonging to any of {@code scoreIds} with the given {@code status}. */
  List<ScoreVersion> findByScoreIdInAndVersionStatus(
      Collection<UUID> scoreIds, VersionStatus status);

  /**
   * Reports whether any of {@code scoreIds} has a version with {@code status} authored by {@code
   * createdBy}.
   */
  boolean existsByScoreIdInAndVersionStatusAndCreatedBy(
      Collection<UUID> scoreIds, VersionStatus status, UUID createdBy);
}
