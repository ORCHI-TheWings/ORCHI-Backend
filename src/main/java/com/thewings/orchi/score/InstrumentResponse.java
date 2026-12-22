package com.thewings.orchi.score;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Schema {@code Instrument}: an instrument of the reference data.
 *
 * @param instrumentId the instrument
 * @param name instrument name, seeded by the database
 */
@Schema(name = "Instrument")
public record InstrumentResponse(UUID instrumentId, String name) {

  /** Returns the response of {@code instrument}. */
  public static InstrumentResponse of(Instrument instrument) {
    return new InstrumentResponse(instrument.getId(), instrument.getName());
  }
}
