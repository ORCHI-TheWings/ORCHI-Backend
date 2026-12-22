package com.thewings.orchi.common.id;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;

/**
 * Generates time-ordered UUID version 7 values (RFC 9562, section 5.7).
 *
 * <p>Layout: 48-bit Unix epoch milliseconds, version {@code 7}, a 12-bit counter ({@code rand_a}),
 * variant {@code 10}, and 62 random bits ({@code rand_b}). The counter follows RFC 9562 section 6.2
 * method 1: it starts at a random value in its lower half for every new millisecond and is
 * incremented for each further value within that millisecond, so values from one generator are
 * strictly increasing even when the clock stands still or moves backwards. When the counter
 * overflows, the timestamp is advanced by one millisecond.
 */
public final class UuidV7 {

  private static final int COUNTER_BITS = 12;
  private static final int COUNTER_MAX = (1 << COUNTER_BITS) - 1;
  private static final int COUNTER_SEED_BOUND = 1 << (COUNTER_BITS - 1);
  private static final long VERSION = 7L;
  private static final long TIMESTAMP_MASK = (1L << 48) - 1;
  private static final long RAND_B_MASK = (1L << 62) - 1;
  private static final long VARIANT_BITS = 1L << 63;

  private final Clock clock;
  private final Random random;
  private long lastMillis = Long.MIN_VALUE;
  private int counter;

  /**
   * Creates a generator.
   *
   * @param clock source of the millisecond timestamp
   * @param random source of the counter seed and the random bits
   */
  public UuidV7(Clock clock, Random random) {
    this.clock = Objects.requireNonNull(clock, "clock");
    this.random = Objects.requireNonNull(random, "random");
  }

  /** Returns the next value, strictly greater than every value this generator returned before. */
  public synchronized UUID next() {
    long millis = clock.millis();
    if (millis > lastMillis) {
      lastMillis = millis;
      counter = random.nextInt(COUNTER_SEED_BOUND);
    } else if (counter < COUNTER_MAX) {
      counter++;
    } else {
      lastMillis++;
      counter = random.nextInt(COUNTER_SEED_BOUND);
    }
    long mostSigBits = ((lastMillis & TIMESTAMP_MASK) << 16) | (VERSION << 12) | counter;
    long leastSigBits = VARIANT_BITS | (random.nextLong() & RAND_B_MASK);
    return new UUID(mostSigBits, leastSigBits);
  }

  /**
   * Reports whether {@code uuid} has version {@code 7} and the RFC 9562 variant (bits {@code 10}).
   */
  public static boolean isV7(UUID uuid) {
    return uuid.version() == (int) VERSION && uuid.variant() == 2;
  }

  /**
   * Returns {@code uuid} if it is a version 7 UUID.
   *
   * @throws IllegalArgumentException if the value is not a version 7 UUID with the RFC 9562 variant
   */
  public static UUID requireV7(UUID uuid) {
    Objects.requireNonNull(uuid, "uuid");
    if (!isV7(uuid)) {
      throw new IllegalArgumentException("Not a UUIDv7: " + uuid);
    }
    return uuid;
  }

  /**
   * Returns the creation instant embedded in a version 7 UUID.
   *
   * @throws IllegalArgumentException if the value is not a version 7 UUID
   */
  public static Instant timestampOf(UUID uuid) {
    return Instant.ofEpochMilli(requireV7(uuid).getMostSignificantBits() >>> 16);
  }
}
