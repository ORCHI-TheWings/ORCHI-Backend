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
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The operations the application exposes under {@code /api/v1} match the specification snapshot
 * {@code src/test/resources/contract/openapi.yaml} (a copy of ORCI-Docs {@code c722e4b}) by method,
 * path and {@code operationId}.
 *
 * <p>Until every feature is in, the application exposes a subset of the 81 operations: no operation
 * may differ from or be missing in the snapshot, and the operations of the features merged so far
 * must be present.
 */
class OpenApiContractTest extends IntegrationTestBase {

  private static final String SNAPSHOT = "/contract/openapi.yaml";
  private static final String PREFIX = "/api/v1";
  private static final Set<String> HTTP_METHODS =
      Set.of("get", "put", "post", "delete", "patch", "head", "options", "trace");

  /** Operations of the merged features plus newly added F20 lifetime stats operation. */
  private static final Set<String> IMPLEMENTED =
      Set.of(
          "login",
          "refreshToken",
          "logout",
          "listUsers",
          "createUser",
          "getUser",
          "updateUser",
          "withdrawUser",
          "changePassword",
          "getLifetimePracticeStats");

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  /** One operation: upper-case method, full path and operation ID. */
  record Operation(String method, String path, String operationId) {}

  @Test
  void implementedOperationsMatchSnapshot() throws Exception {
    Set<Operation> snapshot = snapshotOperations();
    List<Operation> exposed = exposedOperations();

    assertThat(snapshot).hasSize(82);
    assertThat(exposed).doesNotHaveDuplicates();
    assertThat(exposed.stream().map(Operation::operationId)).doesNotHaveDuplicates();
    assertThat(snapshot).containsAll(exposed);
    assertThat(exposed)
        .containsAll(
            snapshot.stream()
                .filter(operation -> IMPLEMENTED.contains(operation.operationId()))
                .toList());
    assertThat(exposed.stream().map(Operation::operationId).collect(Collectors.toSet()))
        .containsAll(IMPLEMENTED);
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
