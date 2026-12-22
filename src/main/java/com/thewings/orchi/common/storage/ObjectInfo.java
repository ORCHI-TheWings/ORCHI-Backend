package com.thewings.orchi.common.storage;

/**
 * Metadata of an existing object returned by {@link ObjectStore#head(String)}.
 *
 * @param contentLength object size in bytes
 * @param contentType MIME content type recorded on the object, or {@code null} if unset
 */
public record ObjectInfo(long contentLength, String contentType) {}
