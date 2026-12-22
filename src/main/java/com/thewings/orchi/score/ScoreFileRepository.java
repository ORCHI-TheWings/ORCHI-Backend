package com.thewings.orchi.score;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Original files of score versions. */
public interface ScoreFileRepository extends JpaRepository<ScoreFile, UUID> {

  /** Returns every file of {@code versionId}, ordered by page order ascending. */
  List<ScoreFile> findByVersionIdOrderByFileOrderAsc(UUID versionId);

  /** Reports whether {@code versionId} already has at least one registered file. */
  boolean existsByVersionId(UUID versionId);
}
