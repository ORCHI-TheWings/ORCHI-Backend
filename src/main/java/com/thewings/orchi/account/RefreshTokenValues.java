package com.thewings.orchi.account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Values of opaque refresh tokens: 256 random bits in URL-safe Base64. The database keeps only the
 * SHA-256 hash of a value, in lower-case hex.
 */
final class RefreshTokenValues {

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final int VALUE_BYTES = 32;

  private RefreshTokenValues() {}

  /** Returns a new random token value. */
  static String next() {
    byte[] bytes = new byte[VALUE_BYTES];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  /** Returns the stored hash of a token value. */
  static String hash(String value) {
    try {
      MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(sha256.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is not available", exception);
    }
  }
}
