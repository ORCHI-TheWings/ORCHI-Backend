package com.thewings.orchi.score;

import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Instrument operations ({@code /instruments}), the read-only reference data of the database seed.
 */
@Service
public class InstrumentService {

  /** Seed order: the seeded IDs follow the order of the instruments in a full score. */
  private static final Sort SEED_ORDER = Sort.by(Sort.Order.asc("id"));

  private final InstrumentRepository instruments;

  InstrumentService(InstrumentRepository instruments) {
    this.instruments = instruments;
  }

  /** Returns every instrument ({@code AUTHENTICATED}), as an array. */
  @Transactional(readOnly = true)
  public List<InstrumentResponse> listInstruments() {
    return instruments.findAll(SEED_ORDER).stream().map(InstrumentResponse::of).toList();
  }

  /**
   * Returns the instrument ({@code AUTHENTICATED}).
   *
   * @throws DomainException {@code 404} when no instrument has this ID
   */
  @Transactional(readOnly = true)
  public InstrumentResponse getInstrument(UUID instrumentId) {
    return instruments
        .findById(instrumentId)
        .map(InstrumentResponse::of)
        .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
  }
}
