package com.thewings.orci.score.file;

import java.nio.charset.StandardCharsets;
import java.util.Set;

/** Verifies file header magic bytes against the declared file extension. */
final class FileSignatures {

  /** Number of leading bytes read from an uploaded object to inspect its signature. */
  static final int HEADER_BYTES = 16;

  private static final byte[] PNG_MAGIC =
      new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
  private static final byte[] JPEG_MAGIC = new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
  private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] FTYP_BOX = "ftyp".getBytes(StandardCharsets.US_ASCII);
  private static final Set<String> HEIC_BRANDS =
      Set.of("heic", "heix", "hevc", "hevx", "mif1", "msf1");

  private FileSignatures() {}

  /** Reports whether {@code header} starts with a valid signature for {@code extension}. */
  static boolean matches(String extension, byte[] header) {
    if (header == null) {
      return false;
    }
    return switch (extension) {
      case "png" -> startsWith(header, PNG_MAGIC);
      case "jpg" -> startsWith(header, JPEG_MAGIC);
      case "pdf" -> startsWith(header, PDF_MAGIC);
      case "heic" -> isHeic(header);
      default -> false;
    };
  }

  private static boolean startsWith(byte[] data, byte[] prefix) {
    if (data.length < prefix.length) {
      return false;
    }
    for (int i = 0; i < prefix.length; i++) {
      if (data[i] != prefix[i]) {
        return false;
      }
    }
    return true;
  }

  private static boolean isHeic(byte[] header) {
    if (header.length < 12) {
      return false;
    }
    for (int i = 0; i < FTYP_BOX.length; i++) {
      if (header[4 + i] != FTYP_BOX[i]) {
        return false;
      }
    }
    String brand = new String(header, 8, 4, StandardCharsets.US_ASCII);
    return HEIC_BRANDS.contains(brand);
  }
}
