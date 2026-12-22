package com.thewings.orchi.common.id;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UuidV7Test {

  private static final Instant T0 = Instant.parse("2026-12-15T00:00:00Z");

  @Test
  void valuesAreVersion7WithTheClockTimestamp() {
    UuidV7 generator = new UuidV7(Clock.fixed(T0, ZoneOffset.UTC), new Random(1));

    UUID uuid = generator.next();

    assertThat(uuid.version()).isEqualTo(7);
    assertThat(uuid.variant()).isEqualTo(2);
    assertThat(UuidV7.timestampOf(uuid)).isEqualTo(T0);
  }

  @Test
  void valuesStrictlyIncreaseWithinOneMillisecondAndPastCounterOverflow() {
    UuidV7 generator = new UuidV7(Clock.fixed(T0, ZoneOffset.UTC), new Random(2));

    List<UUID> values = new ArrayList<>();
    for (int i = 0; i < 5_000; i++) {
      values.add(generator.next());
    }

    for (int i = 1; i < values.size(); i++) {
      assertThat(values.get(i)).isGreaterThan(values.get(i - 1));
    }
    // 5000 values exceed the 12-bit counter of one millisecond, so the timestamp moved on.
    assertThat(UuidV7.timestampOf(values.getLast())).isAfter(T0);
  }
}
