package com.thewings.orci.score.title;

import static com.thewings.orci.support.AuthFixtures.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.thewings.orci.support.AuthFixtures;
import com.thewings.orci.support.AuthFixtures.Account;
import com.thewings.orci.support.IntegrationTestBase;
import com.thewings.orci.support.OrgFixtures;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * Title recognition with the default settings, no {@code orci.title.endpoint}: the application
 * starts without an AI server and tells the app that titles cannot be read.
 */
class ScoreTitleDisabledIT extends IntegrationTestBase {

  @Autowired MockMvc mvc;

  @Autowired ObjectMapper objectMapper;

  @Test
  void answersUnavailable() throws Exception {
    Account c = new AuthFixtures(mvc, objectMapper).newAccount("c");
    UUID r = new OrgFixtures(mvc, objectMapper).createOrchestra(c, "R");

    mvc.perform(
            post("/api/v1/part-groups/{groupId}/scores/recognize-title", r)
                .with(bearer(c.accessToken()))
                .contentType(MediaType.IMAGE_PNG)
                .content("not really a png".getBytes(StandardCharsets.UTF_8)))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("TITLE_RECOGNITION_UNAVAILABLE"));
  }
}
