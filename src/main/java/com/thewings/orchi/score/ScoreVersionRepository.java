package com.thewings.orchi.score;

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

  /**
   * Walks the {@code base_version_id} chain starting at {@code versionId} in a single recursive
   * query and returns the farthest existing ancestor's ID, stopping before any cycle or missing
   * row.
   */
  @Query(
      value =
          """
          WITH RECURSIVE chain(version_id, base_version_id, depth, visited) AS (
            SELECT v.version_id, v.base_version_id, 0, ARRAY[v.version_id]
            FROM score_version v
            WHERE v.version_id = :versionId
            UNION ALL
            SELECT p.version_id, p.base_version_id, c.depth + 1, c.visited || p.version_id
            FROM chain c
            JOIN score_version p ON p.version_id = c.base_version_id
            WHERE c.base_version_id IS NOT NULL
              AND NOT (p.version_id = ANY(c.visited))
              AND c.depth < 1000
          )
          SELECT version_id
          FROM chain
          ORDER BY depth DESC
          LIMIT 1
          """,
      nativeQuery = true)
  Optional<UUID> findBaseChainRootId(UUID versionId);
}
