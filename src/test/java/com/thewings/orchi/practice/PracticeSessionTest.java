package com.thewings.orchi.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thewings.orchi.common.id.Ids;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PracticeSessionTest {

  @Test
  void keepsAUuidV7SessionIdAsIs() {
    UUID sessionId = Ids.next();

    assertThat(session(sessionId).getId()).isEqualTo(sessionId);
  }

  @Test
  void rejectsASessionIdThatIsNotUuidV7() {
    UUID v4 = UUID.randomUUID();
    UUID v7 = Ids.next();
    // Version 7 but variant bits 00 instead of RFC 9562's 10.
    UUID v7WrongVariant =
        new UUID(v7.getMostSignificantBits(), v7.getLeastSignificantBits() & ((1L << 62) - 1));

    assertThatThrownBy(() -> session(v4)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> session(v7WrongVariant)).isInstanceOf(IllegalArgumentException.class);
  }

  private static PracticeSession session(UUID sessionId) {
    return new PracticeSession(
        sessionId,
        Ids.next(),
        Ids.next(),
        Ids.next(),
        "{}",
        120,
        "{}",
        "{}",
        Instant.parse("2026-11-05T09:00:00Z"),
        "fingerprint");
  }
}
