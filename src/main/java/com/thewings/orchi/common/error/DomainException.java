package com.thewings.orchi.common.error;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The only way a service rejects a request.
 *
 * <p>{@link GlobalExceptionHandler} renders it as an {@code application/problem+json} response with
 * the status, title and type of its {@link ProblemCode}, the {@code code} member of a domain code,
 * and every entry of {@link #extensions()} as a further member, for example {@code draftCreatedBy}.
 */
public class DomainException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final transient ProblemCode problem;
  private final transient Map<String, Object> extensions;

  /**
   * Creates a rejection without extension members.
   *
   * @param problem the reason
   */
  public DomainException(ProblemCode problem) {
    this(problem, Map.of());
  }

  /**
   * Creates a rejection with extension members.
   *
   * @param problem the reason
   * @param extensions further members of the problem body, in iteration order; values must not be
   *     {@code null}
   */
  public DomainException(ProblemCode problem, Map<String, Object> extensions) {
    super(Objects.requireNonNull(problem, "problem").title());
    this.problem = problem;
    Map<String, Object> copy = new LinkedHashMap<>();
    extensions.forEach(
        (name, value) ->
            copy.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(value, name)));
    this.extensions = Collections.unmodifiableMap(copy);
  }

  /** Returns the reason of the rejection. */
  public ProblemCode problem() {
    return problem;
  }

  /** Returns the extension members of the problem body, in insertion order. */
  public Map<String, Object> extensions() {
    return extensions;
  }
}
