package com.thewings.orchi.org.announcement;

import com.thewings.orchi.org.Announcement;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** Announcements. */
public interface AnnouncementRepository extends JpaRepository<Announcement, UUID> {

  /** Returns a page of the announcements to the group. */
  Page<Announcement> findByGroupId(UUID groupId, Pageable pageable);

  /** Returns a page of the announcements to any of the groups. */
  Page<Announcement> findByGroupIdIn(Collection<UUID> groupIds, Pageable pageable);

  /** Returns the announcement, locked exclusively until commit. */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select a from Announcement a where a.id = :announcementId")
  Optional<Announcement> findByIdForUpdate(UUID announcementId);
}
