package com.thewings.orchi.org;

import jakarta.validation.constraints.NotBlank;

/**
 * Body of {@code POST /part-groups}: creates an orchestra, the top group of a new tree.
 *
 * @param name group name
 */
public record PartGroupCreateRequest(@NotBlank String name) {}
