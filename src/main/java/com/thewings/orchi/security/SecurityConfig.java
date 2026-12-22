package com.thewings.orchi.security;

import com.thewings.orchi.common.error.ApiErrorCode;
import com.thewings.orchi.common.error.DomainException;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Stateless security configuration.
 *
 * <p>Only the public operations of the specification (sign-up, login, token refresh), the API
 * documentation and the health endpoint are reachable without an access token. Every other request
 * needs {@code Authorization: Bearer <access token>} of an active account; without one it is a
 * {@code 401} problem, and with a token of a withdrawn account a {@code 401} problem with {@code
 * code: ACCOUNT_WITHDRAWN}.
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties({JwtProperties.class, CorsProperties.class})
public class SecurityConfig {

  /** API operations that the specification marks {@code ANONYMOUS}. All of them are POST. */
  private static final String[] PUBLIC_API_POST_PATHS = {
    "/api/v1/users", "/api/v1/auth/login", "/api/v1/auth/refresh"
  };

  /** Documentation and health paths reachable without a Bearer token. */
  private static final String[] PUBLIC_PATHS = {
    "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html", "/actuator/health"
  };

  /** Builds the stateless security filter chain. */
  @Bean
  public SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      AccessTokenService accessTokens,
      AccountStateLookup accounts,
      @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver,
      CorsConfigurationSource corsConfigurationSource)
      throws Exception {
    return http.csrf(csrf -> csrf.disable())
        .cors(cors -> cors.configurationSource(corsConfigurationSource))
        .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .httpBasic(basic -> basic.disable())
        .formLogin(form -> form.disable())
        .logout(logout -> logout.disable())
        .requestCache(cache -> cache.disable())
        .authorizeHttpRequests(
            auth ->
                auth.requestMatchers(HttpMethod.POST, PUBLIC_API_POST_PATHS)
                    .permitAll()
                    .requestMatchers(PUBLIC_PATHS)
                    .permitAll()
                    .anyRequest()
                    .authenticated())
        // Errors are rendered by GlobalExceptionHandler as application/problem+json
        // (no WWW-Authenticate header, so browsers never show a basic-auth popup).
        .exceptionHandling(
            ex ->
                ex.authenticationEntryPoint(
                        (request, response, authException) ->
                            exceptionResolver.resolveException(
                                request,
                                response,
                                null,
                                AccessTokenFilter.hasInactiveAccount(request)
                                    ? new DomainException(ApiErrorCode.ACCOUNT_WITHDRAWN)
                                    : authException))
                    .accessDeniedHandler(
                        (request, response, deniedException) ->
                            exceptionResolver.resolveException(
                                request, response, null, deniedException)))
        .addFilterBefore(
            new AccessTokenFilter(accessTokens, accounts),
            UsernamePasswordAuthenticationFilter.class)
        .build();
  }

  /** Allows the web client origins of {@code orchi.cors.allowed-origins} to call the API. */
  @Bean
  public CorsConfigurationSource corsConfigurationSource(CorsProperties properties) {
    CorsConfiguration config = new CorsConfiguration();
    config.setAllowedOrigins(properties.allowedOrigins());
    config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    config.setAllowedHeaders(List.of("Authorization", "Content-Type"));
    config.setExposedHeaders(List.of("Location"));
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", config);
    return source;
  }

  /**
   * Hashes passwords with BCrypt, stored with an {@code {bcrypt}} prefix so that the algorithm can
   * change later without invalidating existing hashes.
   */
  @Bean
  public PasswordEncoder passwordEncoder() {
    return PasswordEncoderFactories.createDelegatingPasswordEncoder();
  }
}
