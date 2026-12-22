package com.thewings.orchi.practice;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Computes canonical SHA-256 request fingerprints for idempotent session and run creation.
 *
 * <p>All nested JSON objects are canonicalized by sorting keys lexicographically, normalizing
 * equivalent numeric representations (such as {@code 96} and {@code 96.0}), and converting
 * timestamps to UTC ISO-8601 strings so that semantically identical payloads hash identically
 * regardless of JSON key order or offset spelling.
 */
@Component
public class RequestFingerprints {

  private final ObjectMapper objectMapper;

  RequestFingerprints(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  /** Computes the canonical fingerprint of a session creation request. */
  public String forSession(UUID userId, PracticeSessionCreateRequest request) {
    Map<String, Object> canonical = new TreeMap<>();
    canonical.put("accompanimentSnapshot", canonicalize(request.accompanimentSnapshot()));
    canonical.put("bpm", normalizeNumber(request.bpm()));
    canonical.put("judgmentSnapshot", canonicalize(request.judgmentSnapshot()));
    canonical.put("rangeSnapshot", canonicalize(request.rangeSnapshot()));
    canonical.put("scorePartId", request.scorePartId().toString());
    canonical.put("sessionId", request.sessionId().toString());
    canonical.put(
        "startedAt", PracticeClockPolicy.truncateToMicros(request.startedAt()).toString());
    canonical.put("userId", userId.toString());
    canonical.put("versionId", request.versionId().toString());
    return sha256Hex(canonical);
  }

  /** Computes the canonical fingerprint of a run creation request including its feedbacks. */
  public String forRun(UUID sessionId, PracticeRunCreateRequest request) {
    List<Map<String, Object>> feedbacks = new ArrayList<>(request.comprehensiveFeedbacks().size());
    for (ComprehensiveFeedbackCreateRequest feedback : request.comprehensiveFeedbacks()) {
      Map<String, Object> item = new TreeMap<>();
      item.put("analyzerVersion", feedback.analyzerVersion());
      item.put("basisSnapshot", canonicalize(feedback.basisSnapshot()));
      item.put("confidence", normalizeNumber(feedback.confidence()));
      item.put("elementId", feedback.elementId() == null ? null : feedback.elementId().toString());
      item.put("judgmentStatus", feedback.judgmentStatus().name());
      item.put("measureId", feedback.measureId().toString());
      item.put("metricType", feedback.metricType());
      item.put("observationPayload", canonicalize(feedback.observationPayload()));
      feedbacks.add(item);
    }

    Map<String, Object> canonical = new TreeMap<>();
    canonical.put("comprehensiveFeedbacks", feedbacks);
    canonical.put("endedAt", PracticeClockPolicy.truncateToMicros(request.endedAt()).toString());
    canonical.put("rangeSnapshot", canonicalize(request.rangeSnapshot()));
    canonical.put("runNumber", request.runNumber());
    canonical.put("sessionId", sessionId.toString());
    canonical.put(
        "startedAt", PracticeClockPolicy.truncateToMicros(request.startedAt()).toString());
    return sha256Hex(canonical);
  }

  private Object canonicalize(Object value) {
    if (value == null) {
      return null;
    }
    if (value instanceof Map<?, ?> map) {
      Map<String, Object> sorted = new TreeMap<>();
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        sorted.put(String.valueOf(entry.getKey()), canonicalize(entry.getValue()));
      }
      return sorted;
    }
    if (value instanceof List<?> list) {
      List<Object> items = new ArrayList<>(list.size());
      for (Object item : list) {
        items.add(canonicalize(item));
      }
      return items;
    }
    if (value instanceof Number number) {
      return normalizeNumber(number);
    }
    return value;
  }

  private static BigDecimal normalizeNumber(Number number) {
    BigDecimal decimal;
    if (number instanceof BigDecimal bd) {
      decimal = bd;
    } else if (number instanceof BigInteger bi) {
      decimal = new BigDecimal(bi);
    } else if (number instanceof Byte
        || number instanceof Short
        || number instanceof Integer
        || number instanceof Long) {
      decimal = BigDecimal.valueOf(number.longValue());
    } else {
      double d = number.doubleValue();
      if (!Double.isFinite(d)) {
        throw new IllegalArgumentException("Non-finite number in request payload: " + number);
      }
      decimal = BigDecimal.valueOf(d);
    }
    if (decimal.compareTo(BigDecimal.ZERO) == 0) {
      return BigDecimal.ZERO;
    }
    BigDecimal stripped = decimal.stripTrailingZeros();
    return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
  }

  private String sha256Hex(Object canonical) {
    byte[] bytes = objectMapper.writeValueAsBytes(canonical);
    try {
      MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(sha256.digest(bytes));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 algorithm unavailable", exception);
    }
  }
}
