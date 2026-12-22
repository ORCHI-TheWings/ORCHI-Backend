package com.thewings.orchi.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.thewings.orchi.common.id.Ids;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Accounts and tokens for integration tests, created through the public API.
 *
 * <p>All integration tests share one database, so fixtures use {@link #uniqueEmail} instead of
 * fixed addresses. Typical use:
 *
 * <pre>{@code
 * AuthFixtures auth = new AuthFixtures(mvc, objectMapper);
 * Account leader = auth.newAccount("leader");
 * mvc.perform(get("/api/v1/users/" + leader.userId()).with(bearer(leader.accessToken())));
 * }</pre>
 */
public final class AuthFixtures {

  /** Password of every account made by {@link #newAccount}. */
  public static final String PASSWORD = "secret123";

  private final MockMvc mvc;
  private final ObjectMapper json;

  /** Creates fixtures that call the application through {@code mvc}. */
  public AuthFixtures(MockMvc mvc, ObjectMapper json) {
    this.mvc = mvc;
    this.json = json;
  }

  /** An access token and a refresh token, as {@code TokenResponse} returns them. */
  public record Tokens(String accessToken, String refreshToken) {}

  /** A signed-up and logged-in user. */
  public record Account(UUID userId, String email, String password, Tokens tokens) {

    /** Returns the access token of the login. */
    public String accessToken() {
      return tokens.accessToken();
    }

    /** Returns the refresh token of the login. */
    public String refreshToken() {
      return tokens.refreshToken();
    }
  }

  /** Returns an email that no other test uses: {@code <localPart>-<uuid>@orchi.test}. */
  public static String uniqueEmail(String localPart) {
    return localPart + "-" + Ids.next() + "@orchi.test";
  }

  /** Adds {@code Authorization: Bearer <accessToken>} to a MockMvc request. */
  public static RequestPostProcessor bearer(String accessToken) {
    return request -> {
      request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
      return request;
    };
  }

  /** Returns the value stored in {@code refresh_token.token_hash} for a refresh token. */
  public static String refreshTokenHash(String refreshToken) {
    try {
      MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(sha256.digest(refreshToken.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /** Serializes {@code body} as a JSON request body. */
  public String json(Map<String, ?> body) {
    return json.writeValueAsString(body);
  }

  /** Signs up through {@code POST /api/v1/users} and returns the new user ID. */
  public UUID signUp(String email, String password, String displayName) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("email", email);
    body.put("password", password);
    body.put("displayName", displayName);
    JsonNode user = postExpecting("/api/v1/users", body, 201);
    return UUID.fromString(user.get("userId").asString());
  }

  /** Logs in through {@code POST /api/v1/auth/login}. */
  public Tokens login(String email, String password) {
    return tokens(
        postExpecting("/api/v1/auth/login", Map.of("email", email, "password", password), 200));
  }

  /** Replaces a refresh token through {@code POST /api/v1/auth/refresh}. */
  public Tokens refresh(String refreshToken) {
    return tokens(postExpecting("/api/v1/auth/refresh", Map.of("refreshToken", refreshToken), 200));
  }

  /** Signs up a user with a {@link #uniqueEmail} and {@link #PASSWORD}, and logs in. */
  public Account newAccount(String localPart) {
    String email = uniqueEmail(localPart);
    UUID userId = signUp(email, PASSWORD, localPart);
    return new Account(userId, email, PASSWORD, login(email, PASSWORD));
  }

  private static Tokens tokens(JsonNode body) {
    return new Tokens(body.get("accessToken").asString(), body.get("refreshToken").asString());
  }

  private JsonNode postExpecting(String path, Map<String, ?> body, int expectedStatus) {
    try {
      MockHttpServletResponse response =
          mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json(body)))
              .andReturn()
              .getResponse();
      String content = response.getContentAsString(StandardCharsets.UTF_8);
      if (response.getStatus() != expectedStatus) {
        throw new IllegalStateException(
            "POST %s: expected %d but got %d: %s"
                .formatted(path, expectedStatus, response.getStatus(), content));
      }
      return json.readTree(content);
    } catch (IllegalStateException exception) {
      throw exception;
    } catch (Exception exception) {
      throw new IllegalStateException("POST " + path + " failed", exception);
    }
  }
}
