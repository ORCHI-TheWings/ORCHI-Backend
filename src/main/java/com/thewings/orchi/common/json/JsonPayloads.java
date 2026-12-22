package com.thewings.orchi.common.json;

import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Converts JSON payloads between their stored and their API form.
 *
 * <p>Entities keep each {@code jsonb} column as a JSON string attribute; request and response DTOs
 * carry the same payload as {@code Map<String, Object>}. This component is the single conversion
 * point at that boundary.
 */
@Component
public class JsonPayloads {

  private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {};

  private final ObjectMapper objectMapper;

  /** Creates the converter on the application's JSON mapper. */
  public JsonPayloads(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  /**
   * Serializes a JSON object payload for storage.
   *
   * @throws tools.jackson.core.JacksonException if the payload cannot be serialized
   */
  public String write(Map<String, ?> payload) {
    return objectMapper.writeValueAsString(Objects.requireNonNull(payload, "payload"));
  }

  /**
   * Parses a stored JSON object payload.
   *
   * @throws tools.jackson.core.JacksonException if the text is not a JSON object
   */
  public Map<String, Object> read(String json) {
    return objectMapper.readValue(Objects.requireNonNull(json, "json"), OBJECT);
  }
}
