package com.thewings.orchi.score;

import com.thewings.orchi.common.web.ApiPaths;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Instrument operations, {@code /api/v1/instruments} (specification §5.5). Instruments are seeded
 * by the database; the API has no write operations for them.
 */
@Tag(name = "악보")
@RestController
@RequestMapping(ApiPaths.V1)
public class InstrumentController {

  private final InstrumentService instrumentService;

  InstrumentController(InstrumentService instrumentService) {
    this.instrumentService = instrumentService;
  }

  /** {@code listInstruments} ({@code AUTHENTICATED}): every instrument, as an array. */
  @GetMapping("/instruments")
  public List<InstrumentResponse> listInstruments() {
    return instrumentService.listInstruments();
  }

  /** {@code getInstrument} ({@code AUTHENTICATED}). */
  @GetMapping("/instruments/{instrumentId}")
  public InstrumentResponse getInstrument(@PathVariable UUID instrumentId) {
    return instrumentService.getInstrument(instrumentId);
  }
}
