package com.thewings.orchi.infra.s3;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Object storage settings, {@code orchi.storage.*}.
 *
 * <p>{@code endpoint} is the address the backend connects to directly (for example {@code
 * http://minio:9000} inside Docker Compose). {@code publicEndpoint} is the address reachable by
 * clients and is used to sign presigned upload/download URLs (for example {@code
 * http://localhost:9000} locally or {@code https://storage.<domain>} in deployment).
 *
 * @param endpoint internal S3-compatible endpoint used by the backend's {@code S3Client}
 * @param publicEndpoint client-reachable endpoint embedded in presigned URLs
 * @param region signing region
 * @param bucket bucket name (created at startup if absent)
 * @param accessKey S3 access key
 * @param secretKey S3 secret key
 * @param urlTtl default validity duration for presigned URLs
 */
@Validated
@ConfigurationProperties("orchi.storage")
public record StorageProperties(
    @NotNull URI endpoint,
    @NotNull URI publicEndpoint,
    @NotBlank String region,
    @NotBlank String bucket,
    @NotBlank String accessKey,
    @NotBlank String secretKey,
    @NotNull Duration urlTtl) {}
