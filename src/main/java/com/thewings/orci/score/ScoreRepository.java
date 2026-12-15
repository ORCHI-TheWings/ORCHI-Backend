package com.thewings.orci.score;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Scores. */
public interface ScoreRepository extends JpaRepository<Score, UUID> {

  /** Returns a page of the scores owned by the group. */
  Page<Score> findByGroupId(UUID groupId, Pageable pageable);

  /** Returns a page of the scores owned by any of the groups. */
  Page<Score> findByGroupIdIn(Collection<UUID> groupIds, Pageable pageable);

  /** Returns the score, locked exclusively until commit. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select s from Score s where s.id = :scoreId")
  Optional<Score> findByIdForUpdate(UUID scoreId);
}
