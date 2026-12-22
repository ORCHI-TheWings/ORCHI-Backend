package com.thewings.orchi.common.web;

import java.net.URI;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Path conventions of the API.
 *
 * <p>Every controller maps its operations below {@link #V1} with
 * {@code @RequestMapping(ApiPaths.V1)} and uses the paths of the specification after the prefix,
 * for example {@code /users/{userId}}. A {@code 201 Created} response points at the new resource
 * with {@link #location}.
 */
public final class ApiPaths {

  /** Prefix of every API path. */
  public static final String V1 = "/api/v1";

  private ApiPaths() {}

  /**
   * Returns the value of the {@code Location} header of a created resource.
   *
   * @param pathTemplate the resource path after {@link #V1}, for example {@code /users/{userId}}
   * @param variables values of the template variables, in order
   * @return the absolute path, for example {@code /api/v1/users/0193...}
   */
  public static URI location(String pathTemplate, Object... variables) {
    return UriComponentsBuilder.fromPath(V1).path(pathTemplate).buildAndExpand(variables).toUri();
  }
}
