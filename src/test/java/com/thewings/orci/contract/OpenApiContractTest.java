package com.thewings.orci.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thewings.orci.support.IntegrationTestBase;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The document served at {@code /v3/api-docs} matches the specification snapshot {@code
 * src/test/resources/contract/openapi.yaml}: all 77 operations under {@code /api/v1} by method,
 * path and {@code operationId} (no missing and no extra operations), and the schemas changed since
 * specification v1.3 by property name.
 */
class OpenApiContractTest extends IntegrationTestBase {

  private static final String SNAPSHOT = "/contract/openapi.yaml";
  private static final String PREFIX = "/api/v1";
  private static final Set<String> HTTP_METHODS =
      Set.of("get", "put", "post", "delete", "patch", "head", "options", "trace");

  /** Schemas that specification v1.3 or a later one added or changed. */
  private static final List<String> CHANGED_SCHEMAS =
      List.of(
          "PartGroup",
          "PartGroupCreateRequest",
          "ScoreVersionCreateRequest",
          "ScoreEditSaveRequest",
          "MeasureEdit",
          "MusicElementEdits",
          "MusicElementAddition",
          "MusicElementCorrection",
          "AnnotationEdits",
          "SharedAnnotationAddition",
          "PracticeSession",
          "PracticeResultSummary",
          "JudgmentCounts",
          "RangeDisplayNumbers",
          "Score",
          "ScoreCreateRequest",
          "ScoreUpdateRequest",
          "ScorePart",
          "ScorePartCreateRequest",
          "ScorePartUpdateRequest",
          "Measure",
          "MeasureSourcePosition",
          "PixelBox",
          "ScoreTitleRecognition");

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  /** One operation: upper-case method, full path and operation ID. */
  record Operation(String method, String path, String operationId) {}

  @Test
  void allOperationsMatchSnapshot() throws Exception {
    Set<Operation> snapshot = snapshotOperations();
    List<Operation> exposed = exposedOperations();

    assertThat(snapshot).hasSize(77);
    assertThat(exposed).doesNotHaveDuplicates();
    assertThat(exposed.stream().map(Operation::operationId)).doesNotHaveDuplicates();
    assertThat(new HashSet<>(exposed)).containsExactlyInAnyOrderElementsOf(snapshot);
  }

  @Test
  void changedSchemasMatchSnapshot() throws Exception {
    Map<String, Object> snapshot =
        asMap(asMap(snapshotDocument().get("components")).get("schemas"));
    JsonNode exposed = exposedDocument().get("components").get("schemas");

    Map<String, Set<String>> expected = new TreeMap<>();
    Map<String, Set<String>> actual = new TreeMap<>();
    for (String schema : CHANGED_SCHEMAS) {
      assertThat(snapshot).containsKey(schema);
      expected.put(
          schema, new TreeSet<>(asMap(asMap(snapshot.get(schema)).get("properties")).keySet()));
      Set<String> properties = new TreeSet<>();
      exposed
          .path(schema)
          .path("properties")
          .properties()
          .forEach(property -> properties.add(property.getKey()));
      actual.put(schema, properties);
    }

    assertThat(actual).isEqualTo(expected);
  }

  private static Set<Operation> snapshotOperations() throws IOException {
    Set<Operation> operations = new HashSet<>();
    asMap(snapshotDocument().get("paths"))
        .forEach(
            (path, item) ->
                asMap(item)
                    .forEach(
                        (method, operation) -> {
                          if (HTTP_METHODS.contains(method)) {
                            operations.add(
                                new Operation(
                                    method.toUpperCase(Locale.ROOT),
                                    PREFIX + path,
                                    (String) asMap(operation).get("operationId")));
                          }
                        }));
    return operations;
  }

  private static Map<String, Object> snapshotDocument() throws IOException {
    try (InputStream in = OpenApiContractTest.class.getResourceAsStream(SNAPSHOT)) {
      assertThat(in).as("snapshot %s", SNAPSHOT).isNotNull();
      return new Yaml().load(in);
    }
  }

  private List<Operation> exposedOperations() throws Exception {
    JsonNode paths = exposedDocument().get("paths");
    List<Operation> operations = new ArrayList<>();
    for (Map.Entry<String, JsonNode> path : paths.properties()) {
      if (!path.getKey().startsWith(PREFIX + "/")) {
        continue;
      }
      for (Map.Entry<String, JsonNode> operation : path.getValue().properties()) {
        if (HTTP_METHODS.contains(operation.getKey())) {
          operations.add(
              new Operation(
                  operation.getKey().toUpperCase(Locale.ROOT),
                  path.getKey(),
                  operation.getValue().path("operationId").asString(null)));
        }
      }
    }
    return operations;
  }

  private JsonNode exposedDocument() throws Exception {
    String body =
        mvc.perform(get("/v3/api-docs"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    return objectMapper.readTree(body);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asMap(Object value) {
    return (Map<String, Object>) value;
  }
}
