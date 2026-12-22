package com.thewings.orchi.org.announcement;

import com.thewings.orchi.account.UserRepository;
import com.thewings.orchi.common.error.DomainException;
import com.thewings.orchi.common.error.HttpProblem;
import com.thewings.orchi.common.page.PageParams;
import com.thewings.orchi.org.Announcement;
import com.thewings.orchi.org.GroupStatus;
import com.thewings.orchi.org.Membership;
import com.thewings.orchi.org.MembershipRepository;
import com.thewings.orchi.org.MembershipStatus;
import com.thewings.orchi.org.PartGroup;
import com.thewings.orchi.org.PartGroupRepository;
import com.thewings.orchi.org.access.OrgAccess;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Announcement operations ({@code /announcements} and the announcement lists).
 *
 * <p>An announcement belongs to the group it was posted to and is visible to everyone who may see
 * that group ({@code VIEWER(g)}); one outside that view, or of a discarded group, is {@code 404}.
 * Lists show the newest announcement first.
 */
@Service
public class AnnouncementService {

  /** Newest first; the ID, which grows with creation time, orders announcements of one instant. */
  private static final Sort NEWEST_FIRST =
      Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

  private final AnnouncementRepository announcements;
  private final MembershipRepository memberships;
  private final PartGroupRepository groups;
  private final UserRepository users;
  private final OrgAccess access;
  private final Clock clock;

  AnnouncementService(
      AnnouncementRepository announcements,
      MembershipRepository memberships,
      PartGroupRepository groups,
      UserRepository users,
      OrgAccess access,
      Clock clock) {
    this.announcements = announcements;
    this.memberships = memberships;
    this.groups = groups;
    this.users = users;
    this.access = access;
    this.clock = clock;
  }

  /** Returns a page of the announcements posted to the group ({@code VIEWER(g)}). */
  @Transactional(readOnly = true)
  public AnnouncementPage listGroupAnnouncements(UUID callerId, UUID groupId, PageParams paging) {
    access.requireVisible(callerId, groupId);
    return AnnouncementPage.of(
        announcements.findByGroupId(groupId, paging.toPageable(NEWEST_FIRST)));
  }

  /**
   * Returns a page of the announcements to the caller's own groups and their ancestors ({@code
   * SELF}).
   *
   * @throws DomainException {@code 404} when no user has this ID, {@code 403} for another user
   */
  @Transactional(readOnly = true)
  public AnnouncementPage listUserAnnouncements(UUID callerId, UUID userId, PageParams paging) {
    if (!userId.equals(callerId)) {
      throw new DomainException(
          users.existsById(userId) ? HttpProblem.FORBIDDEN : HttpProblem.NOT_FOUND);
    }
    List<UUID> groupIds = ownAndAncestorGroupIds(userId);
    Pageable pageable = paging.toPageable(NEWEST_FIRST);
    Page<Announcement> page =
        groupIds.isEmpty()
            ? Page.empty(pageable)
            : announcements.findByGroupIdIn(groupIds, pageable);
    return AnnouncementPage.of(page);
  }

  /**
   * Posts an announcement to the group with the caller as its author ({@code MANAGER(g)}, {@code
   * announce(body)}).
   */
  @Transactional
  public AnnouncementResponse createAnnouncement(
      UUID callerId, UUID groupId, AnnouncementCreateRequest request) {
    access.requireManager(callerId, groupId);
    Announcement announcement =
        announcements.save(new Announcement(groupId, callerId, request.body(), clock.instant()));
    return AnnouncementResponse.of(announcement);
  }

  /** Returns the announcement ({@code VIEWER(group)}). */
  @Transactional(readOnly = true)
  public AnnouncementResponse getAnnouncement(UUID callerId, UUID announcementId) {
    Announcement announcement =
        announcements
            .findById(announcementId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    access.requireVisible(callerId, announcement.getGroupId());
    return AnnouncementResponse.of(announcement);
  }

  /**
   * Deletes the announcement row ({@code AUTHOR(a) ∨ MANAGER(group)}). The row is locked first, so
   * of two concurrent deletions the second finds nothing and is {@code 404}.
   *
   * @throws DomainException {@code 404} when the announcement does not exist or its group is
   *     outside the caller's view, then {@code 403} when the caller is neither its author nor a
   *     manager of its group
   */
  @Transactional
  public void deleteAnnouncement(UUID callerId, UUID announcementId) {
    Announcement announcement =
        announcements
            .findByIdForUpdate(announcementId)
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    access.requireVisible(callerId, announcement.getGroupId());
    if (!announcement.getAuthorId().equals(callerId)
        && !access.canManage(callerId, announcement.getGroupId())) {
      throw new DomainException(HttpProblem.FORBIDDEN);
    }
    announcements.delete(announcement);
  }

  /**
   * Returns the groups of the user's active memberships and their ancestors, all active. A group is
   * discarded only without active sub-groups, so the ancestors of an active group are active.
   */
  private List<UUID> ownAndAncestorGroupIds(UUID userId) {
    List<UUID> groupIds = new ArrayList<>();
    for (Membership membership :
        memberships.findByUserIdAndMembershipStatusOrderByIdAsc(userId, MembershipStatus.ACTIVE)) {
      Map<UUID, PartGroup> tree =
          groups
              .findByRootGroupIdAndGroupStatus(membership.getRootGroupId(), GroupStatus.ACTIVE)
              .stream()
              .collect(Collectors.toMap(PartGroup::getId, Function.identity()));
      for (PartGroup group = tree.get(membership.getGroupId());
          group != null;
          group = tree.get(group.getParentGroupId())) {
        groupIds.add(group.getId());
      }
    }
    return groupIds;
  }
}
