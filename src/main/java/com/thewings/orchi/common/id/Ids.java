package com.thewings.orchi.common.id;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;

/**
 * Application-wide identifier source.
 *
 * <p>Every entity gets its primary key from {@link #next()} in its constructor, before it is
 * persisted. The only exception is {@code PracticeSession}, whose key is the UUIDv7 the app sent.
 */
public final class Ids {

  private static final UuidV7 GENERATOR = new UuidV7(Clock.systemUTC(), new SecureRandom());

  private Ids() {}

  /** Returns a new time-ordered UUIDv7. */
  public static UUID next() {
    return GENERATOR.next();
  }
}
