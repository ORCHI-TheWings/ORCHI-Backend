package com.thewings.orchi.common.error;

import java.net.URI;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Renders every error as an RFC 9457 problem ({@code application/problem+json}).
 *
 * <p>A {@link DomainException} becomes a problem with the status, title and type of its {@link
 * ProblemCode}, a {@code code} member for a domain code, and its extension members. Validation
 * failures are {@code 400} problems with an {@code errors} array of {@code {field, message}}.
 * Extending {@link ResponseEntityExceptionHandler} gives the standard MVC errors (unreadable JSON,
 * missing parameter, unknown path, unsupported method, ...) the same body shape. Anything else is a
 * {@code 500} problem that does not reveal the cause.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);
  private static final URI ABOUT_BLANK = URI.create("about:blank");

  /**
   * One validation error.
   *
   * @param field the request field or parameter that failed
   * @param message why it failed
   */
  public record FieldErrorResponse(String field, String message) {}

  /** Renders a service rejection. */
  @ExceptionHandler(DomainException.class)
  public ProblemDetail handleDomain(DomainException exception) {
    ProblemDetail problem = problemOf(exception.problem());
    exception.extensions().forEach(problem::setProperty);
    return problem;
  }

  /** Renders a missing or invalid access token, routed here from the security entry point. */
  @ExceptionHandler(AuthenticationException.class)
  public ProblemDetail handleAuthentication(AuthenticationException exception) {
    return problemOf(HttpProblem.UNAUTHORIZED);
  }

  /** Renders a Spring Security authorization failure. */
  @ExceptionHandler(AccessDeniedException.class)
  public ProblemDetail handleAccessDenied(AccessDeniedException exception) {
    return problemOf(HttpProblem.FORBIDDEN);
  }

  /** Renders an unexpected failure without revealing its cause. */
  @ExceptionHandler(Exception.class)
  public ProblemDetail handleUnexpected(Exception exception) {
    LOG.error("Unhandled exception", exception);
    HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
    ProblemDetail problem = ProblemDetail.forStatus(status);
    problem.setTitle(status.getReasonPhrase());
    return problem;
  }

  /** Renders bean-validation failures of a request body. */
  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException exception,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    List<FieldErrorResponse> errors =
        exception.getBindingResult().getFieldErrors().stream()
            .map(error -> new FieldErrorResponse(error.getField(), error.getDefaultMessage()))
            .toList();
    return validationFailure(exception, errors, headers, request);
  }

  /** Renders bean-validation failures of request parameters. */
  @Override
  protected ResponseEntity<Object> handleHandlerMethodValidationException(
      HandlerMethodValidationException exception,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    if (status.value() != HttpStatus.BAD_REQUEST.value()) {
      return super.handleHandlerMethodValidationException(exception, headers, status, request);
    }
    List<FieldErrorResponse> errors =
        exception.getParameterValidationResults().stream()
            .flatMap(
                result ->
                    result.getResolvableErrors().stream()
                        .map(
                            error ->
                                new FieldErrorResponse(
                                    error instanceof FieldError fieldError
                                        ? fieldError.getField()
                                        : result.getMethodParameter().getParameterName(),
                                    error.getDefaultMessage())))
            .toList();
    return validationFailure(exception, errors, headers, request);
  }

  /**
   * Builds the problem body of {@code problem}, without extension members.
   *
   * @param problem the reason
   * @return a problem with status, title, type and, for a domain code, the {@code code} member; the
   *     type {@code about:blank} is left implicit, as in the problems of Spring MVC
   */
  public static ProblemDetail problemOf(ProblemCode problem) {
    ProblemDetail body = ProblemDetail.forStatus(problem.status());
    if (!ABOUT_BLANK.equals(problem.type())) {
      body.setType(problem.type());
    }
    body.setTitle(problem.title());
    if (problem.code() != null) {
      body.setProperty("code", problem.code());
    }
    return body;
  }

  private ResponseEntity<Object> validationFailure(
      Exception exception,
      List<FieldErrorResponse> errors,
      HttpHeaders headers,
      WebRequest request) {
    HttpStatus status = HttpStatus.BAD_REQUEST;
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, "Validation failed");
    problem.setTitle(status.getReasonPhrase());
    problem.setProperty("errors", errors);
    return handleExceptionInternal(exception, problem, headers, status, request);
  }
}
