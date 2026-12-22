package com.thewings.orchi.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.thewings.orchi.support.IntegrationTestBase;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * AT-68: all 82 operations exposed under {@code /api/v1} match the specification snapshot {@code
 * src/test/resources/contract/openapi.yaml} exactly by method, path and {@code operationId} (no
 * missing and no extra operations).
 */
class OpenApiContractTest extends IntegrationTestBase {

  private static final String SNAPSHOT = "/contract/openapi.yaml";
  private static final String PREFIX = "/api/v1";
  private static final Set<String> HTTP_METHODS =
      Set.of("get", "put", "post", "delete", "patch", "head", "options", "trace");

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  /** One operation: upper-case method, full path and operation ID. */
  record Operation(String method, String path, String operationId) {}

  @Test
  void allOperationsMatchSnapshot() throws Exception {
    Set<Operation> snapshot = snapshotOperations();
    List<Operation> exposed = exposedOperations();

    assertThat(snapshot).hasSize(82);
    assertThat(exposed).doesNotHaveDuplicates();
    assertThat(exposed.stream().map(Operation::operationId)).doesNotHaveDuplicates();
    assertThat(new HashSet<>(exposed)).containsExactlyInAnyOrderElementsOf(snapshot);
  }

  private static Set<Operation> snapshotOperations() throws IOException {
    Map<String, Object> document;
    try (InputStream in = OpenApiContractTest.class.getResourceAsStream(SNAPSHOT)) {
      assertThat(in).as("snapshot %s", SNAPSHOT).isNotNull();
      document = new Yaml().load(in);
    }
    Set<Operation> operations = new HashSet<>();
    asMap(document.get("paths"))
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

  private List<Operation> exposedOperations() throws Exception {
    String body =
        mvc.perform(get("/v3/api-docs"))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode paths = objectMapper.readTree(body).get("paths");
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

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asMap(Object value) {
    return (Map<String, Object>) value;
  }
}
