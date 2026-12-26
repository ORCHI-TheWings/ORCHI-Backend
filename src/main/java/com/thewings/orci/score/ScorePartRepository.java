package com.thewings.orci.score;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Parts of scores. */
public interface ScorePartRepository extends JpaRepository<ScorePart, UUID> {

  /** Returns the parts of the score, oldest first. */
  List<ScorePart> findByScoreIdOrderByIdAsc(UUID scoreId);

  /** Reports whether the score has a part with exactly this name. */
  boolean existsByScoreIdAndPartName(UUID scoreId, String partName);

  /** Returns the part, locked exclusively until commit. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from ScorePart p where p.id = :scorePartId")
  Optional<ScorePart> findByIdForUpdate(UUID scorePartId);
}
