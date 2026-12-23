package com.thewings.orci.org;

import jakarta.validation.constraints.NotBlank;

/**
 * Body of {@code POST /part-groups}: creates an orchestra, the top group of a new tree.
 *
 * @param name group name
 * @param kind kind of the group, fixed from then on; {@code ENSEMBLE} when absent or {@code null}
 */
public record PartGroupCreateRequest(@NotBlank String name, GroupKind kind) {

  /** Applies the default kind. */
  public PartGroupCreateRequest {
    if (kind == null) {
      kind = GroupKind.ENSEMBLE;
    }
  }
}
