package com.thewings.orchi.score.file;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.util.unit.DataSize;

/** Unit tests for {@link FileSignatures} and {@link UploadProperties}. */
class FileSignaturesAndUploadPropertiesTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner().withUserConfiguration(ScoreUploadConfig.class);

  @Test
  void verifiesSupportedFileSignatures() {
    byte[] png = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00};
    byte[] jpeg = new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
    byte[] pdf = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
    byte[] bogus = "not-an-image".getBytes(StandardCharsets.US_ASCII);

    assertThat(FileSignatures.matches("png", png)).isTrue();
    assertThat(FileSignatures.matches("png", jpeg)).isFalse();
    assertThat(FileSignatures.matches("jpg", jpeg)).isTrue();
    assertThat(FileSignatures.matches("jpg", png)).isFalse();
    assertThat(FileSignatures.matches("pdf", pdf)).isTrue();
    assertThat(FileSignatures.matches("pdf", bogus)).isFalse();
  }

  @Test
  void heicRequiresHeicMajorOrCompatibleBrandAndRejectsAvifOrGenericMif1Alone() {
    assertThat(FileSignatures.matches("heic", ftypBox("heic", "mif1"))).isTrue();
    assertThat(FileSignatures.matches("heic", ftypBox("mif1", "mif1", "heic"))).isTrue();
    assertThat(FileSignatures.matches("heic", ftypBox("msf1", "msf1", "hevc"))).isTrue();
    assertThat(FileSignatures.matches("heic", ftypBox("mif1"))).isFalse();
    assertThat(FileSignatures.matches("heic", ftypBox("mif1", "mif1", "avif"))).isFalse();
    assertThat(FileSignatures.matches("heic", ftypBox("msf1", "msf1", "avis"))).isFalse();

    // Trailing "heic" outside a 16-byte ftyp box must not be inspected as a compatible brand.
    byte[] mif1WithTrailingHeicOutsideBox = new byte[24];
    System.arraycopy(ftypBox("mif1"), 0, mif1WithTrailingHeicOutsideBox, 0, 16);
    System.arraycopy(
        "heic".getBytes(StandardCharsets.US_ASCII), 0, mif1WithTrailingHeicOutsideBox, 16, 4);
    assertThat(FileSignatures.matches("heic", mif1WithTrailingHeicOutsideBox)).isFalse();
  }

  @Test
  void uploadPropertiesNormalizesContentTypesAndValidatesPerTypeSizeLimits() {
    UploadProperties props =
        new UploadProperties(
            1,
            Set.of(" Image/JPEG ", "IMAGE/PNG"),
            DataSize.ofMegabytes(15),
            DataSize.ofMegabytes(50));

    assertThat(props.allowedContentTypes()).containsExactlyInAnyOrder("image/jpeg", "image/png");
    assertThat(props.maxBytes().toBytes()).isEqualTo(15L * 1024L * 1024L);
    assertThat(props.maxPdfBytes().toBytes()).isEqualTo(50L * 1024L * 1024L);
    assertThat(props.maxBytesFor("image/png")).isEqualTo(15L * 1024L * 1024L);
    assertThat(props.maxBytesFor("application/pdf")).isEqualTo(50L * 1024L * 1024L);
    assertThat(props.isMaxBytesPositive()).isTrue();
    assertThat(props.isMaxPdfBytesPositive()).isTrue();
    assertThat(
            new UploadProperties(
                    1, Set.of("image/png"), DataSize.ofBytes(0), DataSize.ofMegabytes(50))
                .isMaxBytesPositive())
        .isFalse();
    assertThat(
            new UploadProperties(
                    1, Set.of("image/png"), DataSize.ofMegabytes(15), DataSize.ofBytes(0))
                .isMaxPdfBytesPositive())
        .isFalse();
  }

  @Test
  void bindsDefaultAndOverriddenUploadProperties() {
    contextRunner.run(
        context -> {
          UploadProperties defaults = context.getBean(UploadProperties.class);
          assertThat(defaults.maxFiles()).isEqualTo(1);
          assertThat(defaults.allowedContentTypes())
              .containsExactlyInAnyOrder("image/jpeg", "image/png");
          assertThat(defaults.maxBytes()).isEqualTo(DataSize.ofMegabytes(15));
          assertThat(defaults.maxPdfBytes()).isEqualTo(DataSize.ofMegabytes(50));
        });

    contextRunner
        .withPropertyValues(
            "orchi.upload.allowed-content-types=image/png,application/pdf",
            "orchi.upload.max-bytes=10MB",
            "orchi.upload.max-pdf-bytes=40MB")
        .run(
            context -> {
              UploadProperties custom = context.getBean(UploadProperties.class);
              assertThat(custom.allowedContentTypes())
                  .containsExactlyInAnyOrder("image/png", "application/pdf");
              assertThat(custom.maxBytesFor("image/png")).isEqualTo(10L * 1024L * 1024L);
              assertThat(custom.maxBytesFor("application/pdf")).isEqualTo(40L * 1024L * 1024L);
            });
  }

  private static byte[] ftypBox(String majorBrand, String... compatibleBrands) {
    int size = 16 + compatibleBrands.length * 4;
    ByteBuffer buffer = ByteBuffer.allocate(size);
    buffer.putInt(size);
    buffer.put("ftyp".getBytes(StandardCharsets.US_ASCII));
    buffer.put(majorBrand.getBytes(StandardCharsets.US_ASCII));
    buffer.putInt(0);
    for (String brand : compatibleBrands) {
      buffer.put(brand.getBytes(StandardCharsets.US_ASCII));
    }
    return buffer.array();
  }
}
