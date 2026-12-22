package com.thewings.orchi.account;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.page.PageParams;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Paging parameters out of range are a 400 problem instead of reaching the database. */
class UserListPagingIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Test
  void outOfRangePagingIsBadRequest() throws Exception {
    Account caller = new AuthFixtures(mvc, objectMapper).newAccount("pager");

    // The request of the review: page * size overflowed the int offset (500).
    assertThat(invalidFields(list(caller, "1000000", "10000"))).containsExactly("size");
    assertThat(invalidFields(list(caller, String.valueOf(PageParams.MAX_PAGE + 1), "100")))
        .containsExactly("page");
    assertThat(invalidFields(list(caller, "-1", "20"))).containsExactly("page");
    assertThat(invalidFields(list(caller, "0", "0"))).containsExactly("size");
    assertThat(invalidFields(list(caller, "0", "abc"))).containsExactly("size");

    // The largest values pass validation; the caller then lacks the ANY_LEADER permission.
    list(caller, String.valueOf(PageParams.MAX_PAGE), String.valueOf(PageParams.MAX_SIZE))
        .andExpect(status().isForbidden());
  }

  private ResultActions list(Account caller, String page, String size) throws Exception {
    return mvc.perform(
        get("/api/v1/users")
            .param("email", caller.email())
            .param("page", page)
            .param("size", size)
            .with(bearer(caller.accessToken())));
  }

  private List<String> invalidFields(ResultActions result) throws Exception {
    JsonNode problem =
        objectMapper.readTree(
            result
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    List<String> fields = new ArrayList<>();
    problem.get("errors").forEach(error -> fields.add(error.get("field").asString()));
    return fields;
  }
}
