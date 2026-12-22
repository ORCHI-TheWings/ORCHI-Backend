package com.thewings.orchi.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.support.IntegrationTestBase;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** AT-05: the legacy authentication routes are gone and the health endpoint is public. */
class LegacyRoutesRemovedIT extends IntegrationTestBase {

  private static final String CREDENTIALS = "{\"email\":\"a@b.com\",\"password\":\"secret123\"}";

  @Autowired MockMvc mvc;

  @Autowired ApplicationContext context;

  @Test
  void legacyAuthRoutesAreGone() throws Exception {
    List<RequestBuilder> legacyRequests =
        List.of(
            post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content(CREDENTIALS),
            post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(CREDENTIALS),
            get("/api/me"));
    for (RequestBuilder request : legacyRequests) {
      int status = mvc.perform(request).andReturn().getResponse().getStatus();
      assertThat(status).isIn(401, 404).isNotIn(200, 201);
    }

    mvc.perform(get("/actuator/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));

    Collection<RequestMappingInfo> mappings =
        context.getBeansOfType(RequestMappingHandlerMapping.class).values().stream()
            .flatMap(mapping -> mapping.getHandlerMethods().keySet().stream())
            .toList();
    assertThat(mappings).isNotEmpty();
    assertThat(mappings)
        .noneMatch(info -> handles(info, RequestMethod.POST, "/api/auth/signup"))
        .noneMatch(info -> handles(info, RequestMethod.POST, "/api/auth/login"))
        .noneMatch(info -> handles(info, RequestMethod.GET, "/api/me"));
  }

  /** A mapping without a method condition handles every method. */
  private static boolean handles(RequestMappingInfo info, RequestMethod method, String path) {
    Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
    return (methods.isEmpty() || methods.contains(method))
        && info.getPatternValues().contains(path);
  }
}
