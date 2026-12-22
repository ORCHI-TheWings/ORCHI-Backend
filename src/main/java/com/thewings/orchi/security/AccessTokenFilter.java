package com.thewings.orchi.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates a request that carries {@code Authorization: Bearer <access token>}.
 *
 * <p>A valid token of an active account sets an {@link AuthenticatedUser} principal. A valid token
 * of an account that is no longer active leaves the request anonymous and marks it, so that a
 * protected request fails with {@code 401 ACCOUNT_WITHDRAWN} instead of a plain {@code 401}. A
 * missing or invalid token leaves the request anonymous; public operations still work.
 */
final class AccessTokenFilter extends OncePerRequestFilter {

  private static final String BEARER_PREFIX = "Bearer ";
  private static final String INACTIVE_ACCOUNT_ATTRIBUTE =
      AccessTokenFilter.class.getName() + ".INACTIVE_ACCOUNT";

  private final AccessTokenService accessTokens;
  private final AccountStateLookup accounts;
  private final SecurityContextHolderStrategy contextHolder =
      SecurityContextHolder.getContextHolderStrategy();

  AccessTokenFilter(AccessTokenService accessTokens, AccountStateLookup accounts) {
    this.accessTokens = accessTokens;
    this.accounts = accounts;
  }

  /** Reports whether the request carried a valid access token of an account that is not active. */
  static boolean hasInactiveAccount(HttpServletRequest request) {
    return Boolean.TRUE.equals(request.getAttribute(INACTIVE_ACCOUNT_ATTRIBUTE));
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    bearerToken(request)
        .flatMap(accessTokens::verify)
        .ifPresent(userId -> authenticate(request, userId));
    chain.doFilter(request, response);
  }

  private void authenticate(HttpServletRequest request, UUID userId) {
    switch (accounts.stateOf(userId)) {
      case ACTIVE -> {
        SecurityContext context = contextHolder.createEmptyContext();
        context.setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedUser(userId), null, List.of()));
        contextHolder.setContext(context);
      }
      case INACTIVE -> request.setAttribute(INACTIVE_ACCOUNT_ATTRIBUTE, Boolean.TRUE);
      case UNKNOWN -> {
        // Treated like an invalid token: the request stays anonymous.
      }
      default -> throw new IllegalStateException("Unexpected account state");
    }
  }

  private static Optional<String> bearerToken(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header == null
        || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
      return Optional.empty();
    }
    String token = header.substring(BEARER_PREFIX.length()).trim();
    return token.isEmpty() ? Optional.empty() : Optional.of(token);
  }
}
