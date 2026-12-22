package com.thewings.orchi.score;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.support.AuthFixtures;
import com.thewings.orchi.support.AuthFixtures.Account;
import com.thewings.orchi.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AT-24: instruments are seeded reference data, listed as an array and never written. */
class InstrumentIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Test
  void instrumentsAreSeededArray() throws Exception {
    Account u = new AuthFixtures(mvc, objectMapper).newAccount("u");

    // 1. The list is a plain array of the seeded instruments.
    String listBody =
        mvc.perform(get("/api/v1/instruments").with(bearer(u.accessToken())))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    JsonNode list = objectMapper.readTree(listBody);
    assertThat(list.isArray()).isTrue();
    assertThat(list.size()).isGreaterThanOrEqualTo(1);
    for (JsonNode instrument : list) {
      assertThat(instrument.propertyNames()).containsExactlyInAnyOrder("instrumentId", "name");
      assertThat(instrument.get("name").asString()).isNotBlank();
    }
    JsonNode first = list.get(0);

    // 2. The first instrument by its ID.
    String firstId = first.get("instrumentId").asString();
    mvc.perform(get("/api/v1/instruments/" + firstId).with(bearer(u.accessToken())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.instrumentId").value(firstId))
        .andExpect(jsonPath("$.name").value(first.get("name").asString()));

    // 3. An unknown ID is not found.
    mvc.perform(get("/api/v1/instruments/" + Ids.next()).with(bearer(u.accessToken())))
        .andExpect(status().isNotFound());

    // 4. Without a token.
    mvc.perform(get("/api/v1/instruments")).andExpect(status().isUnauthorized());

    // 5. Instruments cannot be created.
    int postStatus =
        mvc.perform(
                post("/api/v1/instruments")
                    .with(bearer(u.accessToken()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of("name", "하프"))))
            .andReturn()
            .getResponse()
            .getStatus();
    assertThat(postStatus).isIn(404, 405);
  }
}
