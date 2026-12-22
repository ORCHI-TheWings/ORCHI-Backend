package com.thewings.orchi.score;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Instruments, the reference data seeded by the baseline migration. */
public interface InstrumentRepository extends JpaRepository<Instrument, UUID> {}
