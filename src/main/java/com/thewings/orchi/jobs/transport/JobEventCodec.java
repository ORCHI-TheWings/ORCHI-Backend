package com.thewings.orchi.jobs.transport;

import com.thewings.orchi.jobs.JobError;
import com.thewings.orchi.jobs.JobEvent;
import com.thewings.orchi.jobs.JobEventType;
import com.thewings.orchi.jobs.JobType;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Decodes AI integration specification section 5.2 {@code JobEvent} (schema version 2) JSON
 * messages into validated {@link JobEvent} instances.
 *
 * <p>Unknown fields are ignored for forward compatibility (specification section 5). Any JSON parse
 * error, unsupported {@code schemaVersion}, missing required field, wrong field type, or domain
 * validation failure throws {@link IllegalArgumentException} so the consumer can log and discard
 * the unprocessable message (SG14).
 */
@Component
public class JobEventCodec {

  /** Only supported contract schema version. */
  public static final int SCHEMA_VERSION = 2;

  private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

  private final ObjectMapper objectMapper;

  /** Creates a codec backed by {@code objectMapper}. */
  public JobEventCodec(ObjectMapper objectMapper) {
    this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
  }

  /**
   * Parses and validates a raw event queue message body.
   *
   * @param body JSON string received from the events queue
   * @return validated {@link JobEvent}
   * @throws IllegalArgumentException if the message cannot be parsed or fails contract validation
   */
  public JobEvent decode(String body) {
    if (body == null || body.isBlank()) {
      throw new IllegalArgumentException("Event body must not be blank");
    }

    JsonNode root;
    try {
      root = objectMapper.readTree(body);
    } catch (JacksonException exception) {
      throw new IllegalArgumentException("Malformed JSON in job event", exception);
    }
    if (root == null || !root.isObject()) {
      throw new IllegalArgumentException("Job event root must be a JSON object");
    }

    int schemaVersion = requireInt(root, "schemaVersion");
    if (schemaVersion != SCHEMA_VERSION) {
      throw new IllegalArgumentException("Unsupported schemaVersion: " + schemaVersion);
    }

    // Required for log tracing per specification §5.2; must be a valid UUID.
    requireUuid(root, "eventId");

    JobEventType eventType = requireEnum(root, "eventType", JobEventType.class);
    UUID jobId = requireUuid(root, "jobId");
    JobType jobType = requireEnum(root, "jobType", JobType.class);
    UUID versionId = requireUuid(root, "versionId");
    int attempt = requireInt(root, "attempt");
    String workerVersion = requireNonBlankString(root, "workerVersion");
    Instant startedAt = requireInstant(root, "startedAt");
    Instant occurredAt = requireInstant(root, "occurredAt");

    Map<String, Object> result = optionalObjectMap(root, "result");
    JobError error = optionalError(root, "error");

    return new JobEvent(
        jobId,
        jobType,
        versionId,
        attempt,
        eventType,
        workerVersion,
        startedAt,
        occurredAt,
        result,
        error);
  }

  private Map<String, Object> optionalObjectMap(JsonNode root, String field) {
    JsonNode node = root.get(field);
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isObject()) {
      throw new IllegalArgumentException(field + " must be a JSON object");
    }
    try {
      return objectMapper.convertValue(node, MAP_TYPE);
    } catch (IllegalArgumentException | JacksonException exception) {
      throw new IllegalArgumentException("Invalid " + field + " object", exception);
    }
  }

  private static JobError optionalError(JsonNode root, String field) {
    JsonNode node = root.get(field);
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isObject()) {
      throw new IllegalArgumentException(field + " must be a JSON object");
    }
    String code = requireNonBlankString(node, "code");
    boolean retryable = requireBoolean(node, "retryable");
    return new JobError(code, retryable);
  }

  private static int requireInt(JsonNode parent, String field) {
    JsonNode node = parent.get(field);
    if (node == null || !node.isIntegralNumber() || !node.canConvertToInt()) {
      throw new IllegalArgumentException(field + " must be an integer");
    }
    return node.intValue();
  }

  private static boolean requireBoolean(JsonNode parent, String field) {
    JsonNode node = parent.get(field);
    if (node == null || !node.isBoolean()) {
      throw new IllegalArgumentException(field + " must be a boolean");
    }
    return node.booleanValue();
  }

  private static String requireNonBlankString(JsonNode parent, String field) {
    JsonNode node = parent.get(field);
    if (node == null || !node.isString()) {
      throw new IllegalArgumentException(field + " must be a string");
    }
    String value = node.asString();
    if (value.isBlank()) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
    return value;
  }

  private static UUID requireUuid(JsonNode parent, String field) {
    String raw = requireNonBlankString(parent, field);
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException(field + " must be a valid UUID", exception);
    }
  }

  private static <E extends Enum<E>> E requireEnum(
      JsonNode parent, String field, Class<E> enumType) {
    String raw = requireNonBlankString(parent, field);
    try {
      return Enum.valueOf(enumType, raw);
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException("Unknown " + field + ": " + raw, exception);
    }
  }

  private static Instant requireInstant(JsonNode parent, String field) {
    String raw = requireNonBlankString(parent, field);
    try {
      return OffsetDateTime.parse(raw).toInstant();
    } catch (DateTimeParseException exception) {
      throw new IllegalArgumentException(field + " must be an ISO-8601 timestamp", exception);
    }
  }
}
