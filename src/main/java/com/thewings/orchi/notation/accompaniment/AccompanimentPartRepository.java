package com.thewings.orchi.notation.accompaniment;

import com.thewings.orchi.notation.AccompanimentPart;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Accompaniment parts of score versions. */
public interface AccompanimentPartRepository extends JpaRepository<AccompanimentPart, UUID> {

  /** Returns all accompaniment parts of {@code versionId}, ordered oldest first. */
  List<AccompanimentPart> findByVersionIdOrderByIdAsc(UUID versionId);
}
