package com.thewings.orchi.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.storage.ObjectInfo;
import com.thewings.orchi.common.storage.ObjectNotFoundException;
import com.thewings.orchi.common.storage.ObjectStore;
import com.thewings.orchi.common.storage.ObjectTooLargeException;
import com.thewings.orchi.common.storage.PresignedDownload;
import com.thewings.orchi.common.storage.PresignedUpload;
import com.thewings.orchi.support.IntegrationTestBase;
import com.thewings.orchi.support.StorageFixtures;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** AT-32, AT-33: S3ObjectStore presigned PUT/GET round-trip and upload validation against MinIO. */
class S3ObjectStoreIT extends IntegrationTestBase {

  private static final byte[] PNG_SIGNATURE =
      new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

  private final HttpClient http = HttpClient.newHttpClient();

  @Autowired ObjectStore objectStore;
  @Autowired S3Client s3Client;
  @Autowired S3Presigner s3Presigner;
  @Autowired StorageProperties storageProperties;

  /** AT-32: presigned PUT, head, readRange, copy, delete and presigned GET round-trip. */
  @Test
  void presignedPutAndGetRoundTripThroughMinio() throws Exception {
    String k1 = "k1-" + Ids.next();
    byte[] payload = pngBytes(100);

    PresignedUpload upload =
        objectStore.presignPut(k1, "image/png", payload.length, Duration.ofMinutes(10));
    assertThat(upload.url()).isNotNull();
    assertThat(upload.expiresAt()).isNotNull();

    HttpResponse<Void> putResponse =
        http.send(
            HttpRequest.newBuilder(upload.url())
                .header("Content-Type", "image/png")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build(),
            HttpResponse.BodyHandlers.discarding());
    assertThat(putResponse.statusCode()).isEqualTo(200);

    assertThat(objectStore.head(k1)).contains(new ObjectInfo(payload.length, "image/png"));
    assertThat(objectStore.readRange(k1, 0, 8)).isEqualTo(PNG_SIGNATURE);

    String k2 = "k2-" + Ids.next();
    objectStore.copy(k1, k2);
    objectStore.delete(k1);

    assertThat(objectStore.head(k1)).isEmpty();
    assertThat(objectStore.head(k2)).contains(new ObjectInfo(payload.length, "image/png"));

    PresignedDownload download = objectStore.presignGet(k2, Duration.ofMinutes(10));
    assertThat(download.url()).isNotNull();
    assertThat(download.expiresAt()).isNotNull();

    HttpResponse<byte[]> getResponse =
        http.send(
            HttpRequest.newBuilder(download.url()).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray());
    assertThat(getResponse.statusCode()).isEqualTo(200);
    assertThat(getResponse.body()).isEqualTo(payload);
  }

  /** AT-33: app creates missing bucket on startup and presigned PUT rejects mismatched uploads. */
  @Test
  void presignedPutRejectsMismatchedUpload() throws Exception {
    // 1) Configured bucket exists (created at startup) AND startup ensureBucketExists() creates a
    // bucket when missing.
    assertThat(
            s3Client.headBucket(
                HeadBucketRequest.builder().bucket(storageProperties.bucket()).build()))
        .isNotNull();
    String missingBucket = "orchi-missing-" + Ids.next();
    assertThatThrownBy(
            () -> s3Client.headBucket(HeadBucketRequest.builder().bucket(missingBucket).build()))
        .isInstanceOf(NoSuchBucketException.class);
    try {
      StorageProperties missingProps =
          new StorageProperties(
              storageProperties.endpoint(),
              storageProperties.publicEndpoint(),
              storageProperties.region(),
              missingBucket,
              storageProperties.accessKey(),
              storageProperties.secretKey(),
              storageProperties.urlTtl());
      new S3ObjectStore(s3Client, s3Presigner, missingProps).ensureBucketExists();
      assertThat(s3Client.headBucket(HeadBucketRequest.builder().bucket(missingBucket).build()))
          .isNotNull();
    } finally {
      s3Client.deleteBucket(DeleteBucketRequest.builder().bucket(missingBucket).build());
    }

    String key = "k3";
    PresignedUpload upload = objectStore.presignPut(key, "image/png", 100, Duration.ofMinutes(10));

    // 2) Wrong Content-Type -> 403.
    HttpResponse<Void> wrongType =
        http.send(
            HttpRequest.newBuilder(upload.url())
                .header("Content-Type", "image/jpeg")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(pngBytes(100)))
                .build(),
            HttpResponse.BodyHandlers.discarding());
    assertThat(wrongType.statusCode()).isEqualTo(403);

    // 3) Wrong Content-Length (101 vs 100) -> 403.
    HttpResponse<Void> wrongLength =
        http.send(
            HttpRequest.newBuilder(upload.url())
                .header("Content-Type", "image/png")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(pngBytes(101)))
                .build(),
            HttpResponse.BodyHandlers.discarding());
    assertThat(wrongLength.statusCode()).isEqualTo(403);

    // 4) Tampered signature -> 403.
    URI tampered = tamperSignature(upload.url());
    HttpResponse<Void> tamperedResponse =
        http.send(
            HttpRequest.newBuilder(tampered)
                .header("Content-Type", "image/png")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(pngBytes(100)))
                .build(),
            HttpResponse.BodyHandlers.discarding());
    assertThat(tamperedResponse.statusCode()).isEqualTo(403);

    assertThat(objectStore.head(key)).isEmpty();

    // 5) Host, port and path-style prefix match orchi.storage.public-endpoint and /{bucket}/k3.
    URI publicEndpoint = storageProperties.publicEndpoint();
    assertThat(upload.url().getHost()).isEqualTo(publicEndpoint.getHost());
    assertThat(upload.url().getPort()).isEqualTo(publicEndpoint.getPort());
    assertThat(upload.url().getPath()).startsWith("/" + storageProperties.bucket() + "/" + key);
  }

  @Test
  void readListKeysAndDeletePrefixWorkThroughMinio() {
    StorageFixtures fixtures = new StorageFixtures(s3Client, storageProperties);
    String prefix = "recognition/test-" + Ids.next() + "/";
    byte[] body = "hello-notation".getBytes(StandardCharsets.UTF_8);

    fixtures.put(prefix + "1/notation.json", body, "application/json");
    fixtures.put(
        prefix + "1/metadata.json", "{}".getBytes(StandardCharsets.UTF_8), "application/json");
    fixtures.put(prefix + "2/notation.json", body, "application/json");

    assertThat(objectStore.read(prefix + "1/notation.json", body.length)).isEqualTo(body);
    assertThatThrownBy(() -> objectStore.read(prefix + "1/notation.json", body.length - 1L))
        .isInstanceOf(ObjectTooLargeException.class);

    assertThat(objectStore.listKeys(prefix))
        .containsExactlyInAnyOrder(
            prefix + "1/notation.json", prefix + "1/metadata.json", prefix + "2/notation.json");

    objectStore.deletePrefix(prefix + "1/");
    assertThat(objectStore.listKeys(prefix)).containsExactly(prefix + "2/notation.json");

    objectStore.deletePrefix(prefix);
    assertThat(objectStore.listKeys(prefix)).isEmpty();
  }

  @Test
  void readRangeHandlesPartialTailPastEndOfObjectAndMissingKey() {
    StorageFixtures fixtures = new StorageFixtures(s3Client, storageProperties);
    String key = "range/test-" + Ids.next();
    byte[] body = "0123456789".getBytes(StandardCharsets.US_ASCII);
    fixtures.put(key, body, "application/octet-stream");

    assertThat(objectStore.readRange(key, 6, 10))
        .isEqualTo("6789".getBytes(StandardCharsets.US_ASCII));
    assertThat(objectStore.readRange(key, body.length, 4)).isEmpty();
    assertThat(objectStore.readRange(key, body.length + 50L, 4)).isEmpty();
    assertThat(objectStore.readRange(key, 0, 0)).isEmpty();
    assertThatThrownBy(() -> objectStore.readRange("missing-" + Ids.next(), 0, 4))
        .isInstanceOf(ObjectNotFoundException.class);
  }

  @Test
  void deletePrefixRejectsBlankPrefixAndPreservesExistingObjects() {
    StorageFixtures fixtures = new StorageFixtures(s3Client, storageProperties);
    String key = "guard/test-" + Ids.next();
    fixtures.put(key, "keep-me".getBytes(StandardCharsets.UTF_8), "text/plain");

    assertThatThrownBy(() -> objectStore.deletePrefix(null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> objectStore.deletePrefix(""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> objectStore.deletePrefix("   "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(objectStore.head(key)).isPresent();
  }

  private static byte[] pngBytes(int totalLength) {
    byte[] bytes = new byte[totalLength];
    System.arraycopy(PNG_SIGNATURE, 0, bytes, 0, PNG_SIGNATURE.length);
    Arrays.fill(bytes, PNG_SIGNATURE.length, totalLength, (byte) 0x42);
    return bytes;
  }

  private static URI tamperSignature(URI original) {
    String raw = original.toString();
    int marker = raw.indexOf("X-Amz-Signature=");
    assertThat(marker).isGreaterThan(0);
    int sigStart = marker + "X-Amz-Signature=".length();
    char current = raw.charAt(sigStart);
    char replacement = current == '0' ? '1' : '0';
    return URI.create(raw.substring(0, sigStart) + replacement + raw.substring(sigStart + 1));
  }
}
