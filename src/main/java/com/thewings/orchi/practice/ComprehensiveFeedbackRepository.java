package com.thewings.orchi.practice;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Comprehensive feedback entries recorded per practice run. */
public interface ComprehensiveFeedbackRepository
    extends JpaRepository<ComprehensiveFeedback, UUID> {

  /** Returns all feedback entries of {@code runId}, ordered by ID. */
  List<ComprehensiveFeedback> findByRunIdOrderByIdAsc(UUID runId);

  /** Returns all feedback entries across every run of {@code sessionId}. */
  @Query(
      "select f from ComprehensiveFeedback f, PracticeRun r "
          + "where f.runId = r.id and r.sessionId = :sessionId "
          + "order by r.runNumber asc, f.id asc")
  List<ComprehensiveFeedback> findBySessionId(UUID sessionId);
}
