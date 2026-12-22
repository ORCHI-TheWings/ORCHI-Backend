package com.thewings.orchi.org;

import com.thewings.orchi.account.spi.WithdrawalHook;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies the organisation rules to an account withdrawal.
 *
 * <p>The account package calls it with the user row locked; this hook then locks the root group of
 * every tree in which the user is an active member, in ascending ID order. A LEADER cannot withdraw
 * ({@link MembershipService#requireLeavable}); after the withdrawal every remaining active
 * membership of the user ends.
 */
@Component
class MembershipWithdrawal implements WithdrawalHook {

  private final MembershipRepository memberships;
  private final MembershipService membershipService;
  private final OrgLock lock;

  MembershipWithdrawal(
      MembershipRepository memberships, MembershipService membershipService, OrgLock lock) {
    this.memberships = memberships;
    this.membershipService = membershipService;
    this.lock = lock;
  }

  @Override
  @Transactional
  public void check(UUID userId) {
    lockActiveMemberships(userId).forEach(membershipService::requireLeavable);
  }

  @Override
  @Transactional
  public void onWithdrawn(UUID userId, Instant at) {
    lockActiveMemberships(userId).forEach(membership -> membership.withdraw(at));
  }

  /** Locks the trees of the user's active memberships and returns them, read after the locks. */
  private List<Membership> lockActiveMemberships(UUID userId) {
    memberships.findRootGroupIdsOfUser(userId, MembershipStatus.ACTIVE).stream()
        .sorted()
        .forEach(lock::acquire);
    return memberships.findByUserIdAndMembershipStatusOrderByIdAsc(userId, MembershipStatus.ACTIVE);
  }
}
