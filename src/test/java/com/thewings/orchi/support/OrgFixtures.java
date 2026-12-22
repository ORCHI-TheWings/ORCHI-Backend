package com.thewings.orchi.support;

import static com.thewings.orchi.support.AuthFixtures.bearer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thewings.orchi.support.AuthFixtures.Account;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Orchestras, part groups and memberships for integration tests, created through the public API.
 *
 * <p>Typical use, with accounts from {@link AuthFixtures}:
 *
 * <pre>{@code
 * OrgFixtures org = new OrgFixtures(mvc, objectMapper);
 * UUID root = org.createOrchestra(conductor, "합주단");
 * UUID violins = org.createSubGroup(conductor, root, "바이올린", partLeader.userId());
 * UUID membership = org.addMember(partLeader, violins, member.userId());
 * }</pre>
 */
public final class OrgFixtures {

  private final MockMvc mvc;
  private final ObjectMapper json;

  /** Creates fixtures that call the application through {@code mvc}. */
  public OrgFixtures(MockMvc mvc, ObjectMapper json) {
    this.mvc = mvc;
    this.json = json;
  }

  /**
   * Creates an orchestra through {@code POST /api/v1/part-groups}; {@code leader} becomes its
   * LEADER.
   *
   * @return the group ID
   */
  public UUID createOrchestra(Account leader, String name) {
    JsonNode group = expect(post("/api/v1/part-groups"), leader, Map.of("name", name), 201);
    return UUID.fromString(group.get("groupId").asString());
  }

  /**
   * Creates a sub-group through {@code POST /api/v1/part-groups/{parentGroupId}/part-groups}.
   *
   * @param manager a LEADER who manages the parent group
   * @param leaderUserId the LEADER of the new group
   * @return the group ID
   */
  public UUID createSubGroup(Account manager, UUID parentGroupId, String name, UUID leaderUserId) {
    JsonNode group =
        expect(
            post("/api/v1/part-groups/" + parentGroupId + "/part-groups"),
            manager,
            Map.of("name", name, "leaderUserId", leaderUserId),
            201);
    return UUID.fromString(group.get("groupId").asString());
  }

  /**
   * Adds a user as a {@code MEMBER} through {@code POST /api/v1/part-groups/{groupId}/memberships}.
   *
   * @param manager a LEADER who manages the group
   * @return the membership ID
   */
  public UUID addMember(Account manager, UUID groupId, UUID userId) {
    JsonNode membership =
        expect(
            post("/api/v1/part-groups/" + groupId + "/memberships"),
            manager,
            Map.of("userId", userId),
            201);
    return UUID.fromString(membership.get("membershipId").asString());
  }

  /**
   * Discards a group through {@code POST /api/v1/part-groups/{groupId}/delete-group}.
   *
   * @param manager a LEADER who manages the group
   */
  public void deleteGroup(Account manager, UUID groupId) {
    expect(post("/api/v1/part-groups/" + groupId + "/delete-group"), manager, null, 200);
  }

  /**
   * Returns the ID of the active membership of {@code user} in {@code groupId}, read through {@code
   * GET /api/v1/users/{userId}/memberships}.
   *
   * @throws IllegalStateException when the user has no active membership in the group
   */
  public UUID membershipId(Account user, UUID groupId) {
    JsonNode page =
        expect(
            get("/api/v1/users/" + user.userId() + "/memberships")
                .param("size", String.valueOf(100)),
            user,
            null,
            200);
    for (JsonNode membership : page.get("content")) {
      if (membership.get("groupId").asString().equals(groupId.toString())) {
        return UUID.fromString(membership.get("membershipId").asString());
      }
    }
    throw new IllegalStateException(
        "User " + user.userId() + " has no active membership in " + groupId);
  }

  /** Sends {@code request} as {@code caller} with an optional JSON body and checks the status. */
  private JsonNode expect(
      MockHttpServletRequestBuilder request,
      Account caller,
      Map<String, ?> body,
      int expectedStatus) {
    request.with(bearer(caller.accessToken()));
    if (body != null) {
      request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }
    try {
      MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
      String content = response.getContentAsString(StandardCharsets.UTF_8);
      if (response.getStatus() != expectedStatus) {
        throw new IllegalStateException(
            "Expected %d but got %d: %s".formatted(expectedStatus, response.getStatus(), content));
      }
      return json.readTree(content);
    } catch (IllegalStateException exception) {
      throw exception;
    } catch (Exception exception) {
      throw new IllegalStateException("Request failed", exception);
    }
  }
}
