package com.thewings.orci.score.file;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

/** Unit tests for {@link FileSignatures} and {@link UploadProperties}. */
class FileSignaturesAndUploadPropertiesTest {

  @Test
  void verifiesSupportedFileSignatures() {
    byte[] png = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00};
    byte[] jpeg = new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
    byte[] pdf = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
    byte[] heic = new byte[] {0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'h', 'e', 'i', 'c', 0x00};
    byte[] bogus = "not-an-image".getBytes(StandardCharsets.US_ASCII);

    assertThat(FileSignatures.matches("png", png)).isTrue();
    assertThat(FileSignatures.matches("png", jpeg)).isFalse();
    assertThat(FileSignatures.matches("jpg", jpeg)).isTrue();
    assertThat(FileSignatures.matches("jpg", png)).isFalse();
    assertThat(FileSignatures.matches("pdf", pdf)).isTrue();
    assertThat(FileSignatures.matches("pdf", bogus)).isFalse();
    assertThat(FileSignatures.matches("heic", heic)).isTrue();
    assertThat(FileSignatures.matches("heic", bogus)).isFalse();
  }

  @Test
  void uploadPropertiesNormalizesContentTypesAndValidatesMaxBytes() {
    UploadProperties props =
        new UploadProperties(1, Set.of(" Image/JPEG ", "IMAGE/PNG"), DataSize.ofMegabytes(15));

    assertThat(props.allowedContentTypes()).containsExactlyInAnyOrder("image/jpeg", "image/png");
    assertThat(props.maxBytes().toBytes()).isEqualTo(15L * 1024L * 1024L);
    assertThat(props.isMaxBytesPositive()).isTrue();
    assertThat(
            new UploadProperties(1, Set.of("image/png"), DataSize.ofBytes(0)).isMaxBytesPositive())
        .isFalse();
  }
}
