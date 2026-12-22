package com.thewings.orchi.org;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Announcement to a group and its sub-groups. It can be deleted but not edited. */
@Entity
@Table(name = "announcement")
@AttributeOverride(name = "id", column = @Column(name = "announcement_id"))
public class Announcement extends UuidEntity {

  @Column(name = "group_id", nullable = false)
  private UUID groupId;

  @Column(name = "author_id", nullable = false)
  private UUID authorId;

  @Column(name = "body", nullable = false)
  private String body;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  /** For JPA. */
  protected Announcement() {}

  /**
   * Creates an announcement.
   *
   * @param groupId target group
   * @param authorId author
   * @param body text
   * @param createdAt creation time
   */
  public Announcement(UUID groupId, UUID authorId, String body, Instant createdAt) {
    super(Ids.next());
    this.groupId = Objects.requireNonNull(groupId, "groupId");
    this.authorId = Objects.requireNonNull(authorId, "authorId");
    this.body = Objects.requireNonNull(body, "body");
    this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
  }

  public UUID getGroupId() {
    return groupId;
  }

  public UUID getAuthorId() {
    return authorId;
  }

  public String getBody() {
    return body;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }
}
