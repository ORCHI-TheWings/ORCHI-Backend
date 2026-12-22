package com.thewings.orchi.practice;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Practice sessions. */
public interface PracticeSessionRepository extends JpaRepository<PracticeSession, UUID> {

  /** Returns a page of sessions owned by {@code userId}. */
  Page<PracticeSession> findByUserId(UUID userId, Pageable pageable);

  /** Returns the session, locked exclusively until commit. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select s from PracticeSession s where s.id = :sessionId")
  Optional<PracticeSession> findByIdForUpdate(UUID sessionId);

  /** Reports whether {@code userId} has any session referencing {@code versionId}. */
  boolean existsByUserIdAndVersionId(UUID userId, UUID versionId);

  /** Reports whether {@code userId} has any session referencing a version of {@code scoreId}. */
  @Query(
      "select (count(s) > 0) from PracticeSession s, ScoreVersion v "
          + "where s.versionId = v.id and s.userId = :userId and v.scoreId = :scoreId")
  boolean existsByUserIdAndScoreId(UUID userId, UUID scoreId);

  /**
   * Returns lightweight {@code (startedAt, creditedSeconds)} projections for sessions of {@code
   * userId} whose {@code startedAt} falls in {@code [rangeStart, rangeEndExclusive)}, avoiding
   * loading {@code jsonb} snapshot columns.
   */
  @Query(
      "select new com.thewings.orchi.practice.PracticeStatRow(s.startedAt, s.creditedSeconds) "
          + "from PracticeSession s "
          + "where s.userId = :userId "
          + "and s.startedAt >= :rangeStart "
          + "and s.startedAt < :rangeEndExclusive "
          + "order by s.startedAt asc, s.id asc")
  List<PracticeStatRow> findStatsByUserIdAndStartedAtInRange(
      UUID userId, Instant rangeStart, Instant rangeEndExclusive);

  /**
   * Returns the sum of {@code creditedSeconds} across all sessions of {@code userId}, or {@code 0}
   * when the user has no sessions.
   */
  @Query(
      "select coalesce(sum(s.creditedSeconds), 0L) from PracticeSession s "
          + "where s.userId = :userId")
  long sumCreditedSecondsByUserId(UUID userId);

  /**
   * Returns IDs of {@code IN_PROGRESS} sessions whose {@code startedAt} is at or before {@code
   * cutoff}, oldest first.
   */
  @Query(
      "select s.id from PracticeSession s "
          + "where s.sessionStatus = com.thewings.orchi.practice.SessionStatus.IN_PROGRESS "
          + "and s.startedAt <= :cutoff "
          + "order by s.startedAt asc, s.id asc")
  List<UUID> findStaleInProgressIds(Instant cutoff);
}
