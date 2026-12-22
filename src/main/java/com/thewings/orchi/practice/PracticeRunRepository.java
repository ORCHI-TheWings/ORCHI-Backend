package com.thewings.orchi.practice;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Practice runs belonging to practice sessions. */
public interface PracticeRunRepository extends JpaRepository<PracticeRun, UUID> {

  /** Returns all runs of {@code sessionId}, ordered by {@code runNumber} and ID. */
  List<PracticeRun> findBySessionIdOrderByRunNumberAscIdAsc(UUID sessionId);

  /** Returns the run with {@code runNumber} inside {@code sessionId}, if already stored. */
  Optional<PracticeRun> findBySessionIdAndRunNumber(UUID sessionId, int runNumber);
}
