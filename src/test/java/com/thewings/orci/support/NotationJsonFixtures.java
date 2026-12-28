package com.thewings.orci.support;

import com.thewings.orci.common.id.Ids;
import com.thewings.orci.notation.ElementType;
import com.thewings.orci.notation.RecognitionStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Test-only factory for AI integration specification section 5.5 {@code notation.json} payloads,
 * companion {@code score.musicxml}/{@code metadata.json} artifacts, SHA-256 digests and section 5.2
 * {@code RecognitionOutput} event maps.
 */
public final class NotationJsonFixtures {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Minimal valid MusicXML document stored alongside {@code notation.json} in attempt prefixes. */
  public static final byte[] SAMPLE_MUSIC_XML =
      ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + "<score-partwise version=\"4.0\"/>\n")
          .getBytes(StandardCharsets.UTF_8);

  /** Minimal section 5.4 {@code metadata.json} without {@code layout}. */
  public static final byte[] SAMPLE_METADATA_JSON =
      ("{\"schemaVersion\":2,\"musicXmlVersion\":\"4.0\",\"title\":null,\"partCount\":2,"
              + "\"scoreAudioOffsetMs\":null,"
              + "\"image\":{\"original\":{\"width\":2480,\"height\":3508},"
              + "\"processed\":{\"width\":2480,\"height\":3508},\"scale\":1.0},"
              + "\"stages\":[{\"name\":\"omr\",\"engine\":\"test\",\"version\":\"0.1.0\","
              + "\"applied\":true,\"durationMs\":100}]}")
          .getBytes(StandardCharsets.UTF_8);

  private NotationJsonFixtures() {}

  /**
   * Builds the canonical two-part section 5.5 {@code notation.json} without {@code layout}: 2 parts
   * (with synthetic {@code scorePartId} UUIDs), 3 measures per part (6 total), 10 elements total
   * with 1 {@code UNCERTAIN}, and {@code sourcePosition = {"fileOrder": 0, "bbox": null}} on every
   * element.
   */
  public static Artifact twoPartStandard(UUID jobId, UUID versionId, UUID fileId) {
    return build(jobId, versionId, fileId, 2);
  }

  /**
   * Builds the canonical two-part section 5.5 {@code notation.json} bound to explicit {@code
   * part1Id} and {@code part2Id}: 2 parts, 3 measures per part (6 total), 10 elements total with 1
   * {@code UNCERTAIN}, and {@code sourcePosition = {"fileOrder": 0, "bbox": null}} on every
   * element.
   */
  public static Artifact twoPartStandard(
      UUID jobId, UUID versionId, UUID fileId, UUID part1Id, UUID part2Id) {
    Objects.requireNonNull(part1Id, "part1Id");
    Objects.requireNonNull(part2Id, "part2Id");
    return build(jobId, versionId, fileId, List.of(part1Id, part2Id));
  }

  /**
   * Builds a section 5.5 {@code notation.json} with {@code partCount} parts using synthetic {@code
   * scorePartId} UUIDs (3 measures and 5 elements per part; 1 {@code UNCERTAIN} element in part 0),
   * without {@code layout}.
   */
  public static Artifact build(UUID jobId, UUID versionId, UUID fileId, int partCount) {
    if (partCount < 1) {
      throw new IllegalArgumentException("partCount must be >= 1");
    }
    List<UUID> syntheticPartIds = new ArrayList<>(partCount);
    for (int i = 0; i < partCount; i++) {
      syntheticPartIds.add(Ids.next());
    }
    return build(jobId, versionId, fileId, syntheticPartIds);
  }

  /**
   * Builds a section 5.5 {@code notation.json} with one part per entry in {@code scorePartIds} (3
   * measures and 5 elements per part; 1 {@code UNCERTAIN} element in part 0), without {@code
   * layout}.
   */
  public static Artifact build(UUID jobId, UUID versionId, UUID fileId, List<UUID> scorePartIds) {
    Objects.requireNonNull(jobId, "jobId");
    Objects.requireNonNull(versionId, "versionId");
    Objects.requireNonNull(fileId, "fileId");
    Objects.requireNonNull(scorePartIds, "scorePartIds");
    if (scorePartIds.isEmpty()) {
      throw new IllegalArgumentException("scorePartIds must not be empty");
    }

    ObjectNode root = MAPPER.createObjectNode();
    root.put("schemaVersion", 2);
    root.put("jobId", jobId.toString());
    root.put("versionId", versionId.toString());

    ArrayNode pages = root.putArray("pages");
    ObjectNode page = pages.addObject();
    page.put("fileId", fileId.toString());
    page.put("fileOrder", 0);
    page.put("width", 2480);
    page.put("height", 3508);

    ArrayNode parts = root.putArray("parts");
    int measureCount = 0;
    int elementCount = 0;
    int uncertainCount = 0;

    for (int partIndex = 0; partIndex < scorePartIds.size(); partIndex++) {
      UUID scorePartId =
          Objects.requireNonNull(scorePartIds.get(partIndex), "scorePartIds[" + partIndex + "]");
      ObjectNode part = parts.addObject();
      part.put("partIndex", partIndex);
      part.put("scorePartId", scorePartId.toString());
      part.put("name", "Part " + (partIndex + 1));
      ArrayNode measures = part.putArray("measures");

      for (int m = 1; m <= 3; m++) {
        ObjectNode measure = measures.addObject();
        measure.put("stableKey", "m-" + partIndex + "-" + m);
        measure.put("displayNumber", Integer.toString(m));
        measure.put("playOrder", m);
        putNoBboxSourcePosition(measure, 0);
        ArrayNode elements = measure.putArray("elements");

        if (m == 1) {
          addSymbolElement(
              elements,
              "e-" + partIndex + "-1-1",
              0.0,
              0.0,
              timeSignaturePayload(4, 4),
              "RECOGNIZED");
          String secondStatus = partIndex == 0 ? "UNCERTAIN" : "RECOGNIZED";
          addNoteElement(
              elements,
              "e-" + partIndex + "-1-2",
              0.0,
              1.0,
              notePayload("G", 0, 4, "quarter"),
              secondStatus);
          elementCount += 2;
          if ("UNCERTAIN".equals(secondStatus)) {
            uncertainCount++;
          }
        } else if (m == 2) {
          addNoteElement(
              elements,
              "e-" + partIndex + "-2-1",
              0.0,
              1.0,
              notePayload("A", 0, 4, "quarter"),
              "RECOGNIZED");
          addRestElement(
              elements, "e-" + partIndex + "-2-2", 1.0, 1.0, restPayload("quarter"), "RECOGNIZED");
          elementCount += 2;
        } else {
          addNoteElement(
              elements,
              "e-" + partIndex + "-3-1",
              0.0,
              2.0,
              notePayload("B", 0, 4, "half"),
              "RECOGNIZED");
          elementCount += 1;
        }
        measureCount++;
      }
    }

    Summary summary = new Summary(scorePartIds.size(), measureCount, elementCount, uncertainCount);
    return fromNode(root, summary);
  }

  /**
   * Builds a section 5.5 {@code notation.json} from explicit part, measure and element definitions.
   *
   * <p>Every element in {@code parts} must have a worker-emittable status ({@link
   * RecognitionStatus#RECOGNIZED} or {@link RecognitionStatus#UNCERTAIN}). Every measure has the
   * area of {@link RecognitionFixtures#DEFAULT_MEASURE_SOURCE_POSITION} and no {@code page}, as a
   * worker result written before the field existed.
   */
  public static Artifact fromParts(
      UUID jobId, UUID versionId, UUID fileId, List<PartInput> partInputs) {
    Objects.requireNonNull(jobId, "jobId");
    Objects.requireNonNull(versionId, "versionId");
    Objects.requireNonNull(fileId, "fileId");
    Objects.requireNonNull(partInputs, "partInputs");
    if (partInputs.isEmpty()) {
      throw new IllegalArgumentException("partInputs must not be empty");
    }

    ObjectNode root = MAPPER.createObjectNode();
    root.put("schemaVersion", 2);
    root.put("jobId", jobId.toString());
    root.put("versionId", versionId.toString());

    ArrayNode pages = root.putArray("pages");
    ObjectNode page = pages.addObject();
    page.put("fileId", fileId.toString());
    page.put("fileOrder", 0);
    page.put("width", 2480);
    page.put("height", 3508);

    ArrayNode parts = root.putArray("parts");
    int measureCount = 0;
    int elementCount = 0;
    int uncertainCount = 0;

    for (PartInput partInput : partInputs) {
      ObjectNode part = parts.addObject();
      part.put("partIndex", partInput.partIndex());
      if (partInput.scorePartId() != null) {
        part.put("scorePartId", partInput.scorePartId().toString());
      }
      if (partInput.name() == null) {
        part.putNull("name");
      } else {
        part.put("name", partInput.name());
      }
      ArrayNode measures = part.putArray("measures");

      for (MeasureInput measureInput : partInput.measures()) {
        ObjectNode measure = measures.addObject();
        measure.put("stableKey", measureInput.stableKey());
        measure.put("displayNumber", measureInput.displayNumber());
        measure.put("playOrder", measureInput.playOrder());
        ObjectNode measurePosition = measure.putObject("sourcePosition");
        measurePosition.put("fileOrder", 0);
        measurePosition.set(
            "bbox",
            MAPPER.valueToTree(RecognitionFixtures.DEFAULT_MEASURE_SOURCE_POSITION.get("bbox")));

        ArrayNode elements = measure.putArray("elements");
        for (ElementInput elementInput : measureInput.elements()) {
          ObjectNode element = elements.addObject();
          element.put("stableKey", elementInput.stableKey());
          element.put("elementType", elementInput.elementType().name());
          element.put("beatOffset", elementInput.beatOffset());
          element.put("duration", elementInput.duration());
          element.set("valuePayload", MAPPER.valueToTree(elementInput.valuePayload()));
          element.set("sourcePosition", normalizeSourcePosition(elementInput.sourcePosition()));
          element.put("recognitionStatus", elementInput.recognitionStatus().name());
          element.putNull("confidence");

          elementCount++;
          if (elementInput.recognitionStatus() == RecognitionStatus.UNCERTAIN) {
            uncertainCount++;
          }
        }
        measureCount++;
      }
    }

    Summary summary = new Summary(partInputs.size(), measureCount, elementCount, uncertainCount);
    return fromNode(root, summary);
  }

  /** Wraps an existing JSON object node and its summary into a hashed {@link Artifact}. */
  public static Artifact fromNode(ObjectNode root, Summary summary) {
    Objects.requireNonNull(root, "root");
    Objects.requireNonNull(summary, "summary");
    byte[] bytes = MAPPER.writeValueAsString(root).getBytes(StandardCharsets.UTF_8);
    return fromBytes(bytes, summary);
  }

  /** Wraps raw UTF-8 {@code notation.json} bytes and a summary into a hashed {@link Artifact}. */
  public static Artifact fromBytes(byte[] bytes, Summary summary) {
    Objects.requireNonNull(bytes, "bytes");
    Objects.requireNonNull(summary, "summary");
    return new Artifact(bytes.clone(), bytes.length, sha256Hex(bytes), summary);
  }

  /**
   * Parses {@code notation.json} bytes into a mutable {@link ObjectNode} for targeted mutations.
   */
  public static ObjectNode parseObject(byte[] bytes) {
    Objects.requireNonNull(bytes, "bytes");
    return (ObjectNode) MAPPER.readTree(bytes);
  }

  /** Returns the attempt storage prefix {@code recognition/{versionId}/{jobId}/{attempt}/}. */
  public static String attemptPrefix(UUID versionId, UUID jobId, int attempt) {
    return "recognition/" + versionId + "/" + jobId + "/" + attempt + "/";
  }

  /**
   * Uploads {@code score.musicxml}, {@code metadata.json} and {@code notation.json} under {@code
   * prefix} in the section 6.3 write order.
   */
  public static void putAttemptOutputs(StorageFixtures storage, String prefix, Artifact notation) {
    Objects.requireNonNull(storage, "storage");
    Objects.requireNonNull(prefix, "prefix");
    Objects.requireNonNull(notation, "notation");
    storage.put(prefix + "score.musicxml", SAMPLE_MUSIC_XML, "application/xml");
    storage.put(prefix + "metadata.json", SAMPLE_METADATA_JSON, "application/json");
    storage.put(prefix + "notation.json", notation.bytes(), "application/json");
  }

  /** Computes the lowercase hexadecimal SHA-256 digest of {@code bytes}. */
  public static String sha256Hex(byte[] bytes) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(bytes));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 algorithm unavailable", exception);
    }
  }

  private static void addSymbolElement(
      ArrayNode elements,
      String stableKey,
      double beatOffset,
      double duration,
      ObjectNode valuePayload,
      String recognitionStatus) {
    addElement(
        elements, stableKey, "SYMBOL", beatOffset, duration, valuePayload, recognitionStatus);
  }

  private static void addNoteElement(
      ArrayNode elements,
      String stableKey,
      double beatOffset,
      double duration,
      ObjectNode valuePayload,
      String recognitionStatus) {
    addElement(elements, stableKey, "NOTE", beatOffset, duration, valuePayload, recognitionStatus);
  }

  private static void addRestElement(
      ArrayNode elements,
      String stableKey,
      double beatOffset,
      double duration,
      ObjectNode valuePayload,
      String recognitionStatus) {
    addElement(elements, stableKey, "REST", beatOffset, duration, valuePayload, recognitionStatus);
  }

  private static void addElement(
      ArrayNode elements,
      String stableKey,
      String elementType,
      double beatOffset,
      double duration,
      ObjectNode valuePayload,
      String recognitionStatus) {
    ObjectNode element = elements.addObject();
    element.put("stableKey", stableKey);
    element.put("elementType", elementType);
    element.put("beatOffset", beatOffset);
    element.put("duration", duration);
    element.set("valuePayload", valuePayload);
    putNoBboxSourcePosition(element, 0);
    element.put("recognitionStatus", recognitionStatus);
    element.putNull("confidence");
  }

  private static ObjectNode normalizeSourcePosition(Map<String, Object> raw) {
    ObjectNode node = (ObjectNode) MAPPER.valueToTree(raw);
    if (!node.has("fileOrder")) {
      int order =
          node.has("page")
                  && node.get("page").isIntegralNumber()
                  && node.get("page").intValue() >= 0
              ? node.get("page").intValue()
              : 0;
      node.put("fileOrder", order);
    }
    if (!node.has("bbox")) {
      node.putNull("bbox");
    }
    return node;
  }

  private static void putNoBboxSourcePosition(ObjectNode target, int fileOrder) {
    ObjectNode sourcePosition = target.putObject("sourcePosition");
    sourcePosition.put("fileOrder", fileOrder);
    sourcePosition.putNull("bbox");
  }

  private static ObjectNode timeSignaturePayload(int beats, int beatType) {
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("symbolType", "TIME_SIGNATURE");
    payload.put("beats", beats);
    payload.put("beatType", beatType);
    return payload;
  }

  private static ObjectNode notePayload(String step, int alter, int octave, String noteType) {
    ObjectNode payload = MAPPER.createObjectNode();
    ObjectNode pitch = payload.putObject("pitch");
    pitch.put("step", step);
    pitch.put("alter", alter);
    pitch.put("octave", octave);
    payload.put("noteType", noteType);
    payload.put("dots", 0);
    payload.put("voice", 1);
    payload.put("staff", 1);
    payload.put("chord", false);
    payload.putNull("tie");
    payload.put("grace", false);
    return payload;
  }

  private static ObjectNode restPayload(String noteType) {
    ObjectNode payload = MAPPER.createObjectNode();
    payload.put("noteType", noteType);
    payload.put("dots", 0);
    payload.put("voice", 1);
    payload.put("staff", 1);
    payload.put("measureRest", false);
    return payload;
  }

  /** Input specification for one part in {@link #fromParts}. */
  public record PartInput(
      int partIndex, UUID scorePartId, String name, List<MeasureInput> measures) {

    /** Creates a part input without {@code scorePartId} (for negative contract tests). */
    public PartInput(int partIndex, String name, List<MeasureInput> measures) {
      this(partIndex, null, name, measures);
    }
  }

  /** Input specification for one measure in {@link #fromParts}. */
  public record MeasureInput(
      String stableKey, String displayNumber, int playOrder, List<ElementInput> elements) {}

  /** Input specification for one musical element in {@link #fromParts}. */
  public record ElementInput(
      String stableKey,
      ElementType elementType,
      double beatOffset,
      double duration,
      Map<String, Object> valuePayload,
      Map<String, Object> sourcePosition,
      RecognitionStatus recognitionStatus) {}

  /** Section 5.2 {@code RecognitionOutput.summary} counts. */
  public record Summary(
      int partCount, int measureCount, int elementCount, int uncertainElementCount) {

    /** Returns a mutable map matching the JSON schema of {@code result.summary}. */
    public Map<String, Object> toMap() {
      Map<String, Object> map = new LinkedHashMap<>();
      map.put("partCount", partCount);
      map.put("measureCount", measureCount);
      map.put("elementCount", elementCount);
      map.put("uncertainElementCount", uncertainElementCount);
      return map;
    }
  }

  /**
   * Serialized {@code notation.json} bytes with exact {@code byteSize}, {@code sha256} and counts.
   */
  public record Artifact(byte[] bytes, long byteSize, String sha256, Summary summary) {

    /** Defensive copy of the payload bytes. */
    public Artifact {
      bytes = Objects.requireNonNull(bytes, "bytes").clone();
      Objects.requireNonNull(sha256, "sha256");
      Objects.requireNonNull(summary, "summary");
    }

    /** Returns a defensive copy of the serialized {@code notation.json} bytes. */
    @Override
    public byte[] bytes() {
      return bytes.clone();
    }

    /**
     * Builds a mutable section 5.2 {@code RecognitionOutput} map pointing to {@code prefix} inside
     * {@code bucket}.
     */
    public Map<String, Object> toEventResult(String bucket, String prefix) {
      Map<String, Object> notationRef = new LinkedHashMap<>();
      notationRef.put("bucket", bucket);
      notationRef.put("key", prefix + "notation.json");
      notationRef.put("byteSize", byteSize);
      notationRef.put("sha256", sha256);

      Map<String, Object> musicXmlRef = new LinkedHashMap<>();
      musicXmlRef.put("bucket", bucket);
      musicXmlRef.put("key", prefix + "score.musicxml");
      musicXmlRef.put("byteSize", (long) SAMPLE_MUSIC_XML.length);
      musicXmlRef.put("sha256", sha256Hex(SAMPLE_MUSIC_XML));

      Map<String, Object> metadataRef = new LinkedHashMap<>();
      metadataRef.put("bucket", bucket);
      metadataRef.put("key", prefix + "metadata.json");
      metadataRef.put("byteSize", (long) SAMPLE_METADATA_JSON.length);
      metadataRef.put("sha256", sha256Hex(SAMPLE_METADATA_JSON));

      Map<String, Object> result = new LinkedHashMap<>();
      result.put("notation", notationRef);
      result.put("musicXml", musicXmlRef);
      result.put("metadata", metadataRef);
      result.put("summary", summary.toMap());
      return result;
    }
  }
}
