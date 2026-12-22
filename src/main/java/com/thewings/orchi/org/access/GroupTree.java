package com.thewings.orchi.org.access;

import com.thewings.orchi.org.PartGroup;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The active groups of one organisation tree, for walking up and down the tree in memory. */
final class GroupTree {

  private final Map<UUID, PartGroup> byId = new HashMap<>();
  private final Map<UUID, List<PartGroup>> children = new HashMap<>();

  /**
   * Builds the tree of the given groups.
   *
   * @param activeGroups every active group of one tree; a discarded group has no active sub-groups,
   *     so the active groups always form a tree
   */
  GroupTree(List<PartGroup> activeGroups) {
    for (PartGroup group : activeGroups) {
      byId.put(group.getId(), group);
      if (group.getParentGroupId() != null) {
        children.computeIfAbsent(group.getParentGroupId(), parent -> new ArrayList<>()).add(group);
      }
    }
  }

  /** Returns the active group, or {@code null} when the tree has no active group with this ID. */
  PartGroup get(UUID groupId) {
    return byId.get(groupId);
  }

  /** Reports whether {@code ancestorId} is {@code groupId} or one of its ancestors. */
  boolean isAncestorOrSelf(UUID ancestorId, UUID groupId) {
    for (PartGroup group = byId.get(groupId);
        group != null;
        group = byId.get(group.getParentGroupId())) {
      if (group.getId().equals(ancestorId)) {
        return true;
      }
    }
    return false;
  }

  /** Returns {@code groupId} and its ancestors up to the root. */
  List<UUID> ancestorsOrSelf(UUID groupId) {
    List<UUID> ancestors = new ArrayList<>();
    for (PartGroup group = byId.get(groupId);
        group != null;
        group = byId.get(group.getParentGroupId())) {
      ancestors.add(group.getId());
    }
    return ancestors;
  }

  /** Returns {@code groupId} and every active group below it. */
  List<UUID> descendantsOrSelf(UUID groupId) {
    List<UUID> descendants = new ArrayList<>();
    Deque<UUID> pending = new ArrayDeque<>();
    if (byId.containsKey(groupId)) {
      pending.add(groupId);
    }
    while (!pending.isEmpty()) {
      UUID current = pending.poll();
      descendants.add(current);
      children.getOrDefault(current, List.of()).forEach(child -> pending.add(child.getId()));
    }
    return descendants;
  }
}
