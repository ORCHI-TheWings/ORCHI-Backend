package com.thewings.orchi.practice;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Practice reports, at most one per session. */
public interface PracticeReportRepository extends JpaRepository<PracticeReport, UUID> {

  /** Returns the report of {@code sessionId}, if one was generated. */
  Optional<PracticeReport> findBySessionId(UUID sessionId);
}
