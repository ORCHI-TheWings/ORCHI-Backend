package com.thewings.orchi.common.id;

import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.Hibernate;
import org.springframework.data.domain.Persistable;

/**
 * Base class of every entity: a UUID primary key assigned by the application.
 *
 * <p>Subclasses rename the key column with {@code @AttributeOverride(name = "id", ...)}. Because
 * the key is known before the row exists, the entity reports itself as new until it is persisted or
 * loaded, so Spring Data's {@code save} calls {@code persist} (one {@code INSERT}) instead of
 * {@code merge} (a {@code SELECT} first).
 */
@MappedSuperclass
public abstract class UuidEntity implements Persistable<UUID> {

  @Id
  @Column(name = "id", nullable = false, updatable = false)
  private UUID id;

  @Transient private boolean newEntity = true;

  /** For JPA. */
  protected UuidEntity() {}

  /**
   * Creates an entity with the given key.
   *
   * @param id the primary key, normally {@link Ids#next()}
   */
  protected UuidEntity(UUID id) {
    this.id = Objects.requireNonNull(id, "id");
  }

  @Override
  public UUID getId() {
    return id;
  }

  @Override
  public boolean isNew() {
    return newEntity;
  }

  @PostPersist
  @PostLoad
  void markPersisted() {
    newEntity = false;
  }

  @Override
  public boolean equals(Object other) {
    if (this == other) {
      return true;
    }
    if (other == null || Hibernate.getClass(this) != Hibernate.getClass(other)) {
      return false;
    }
    return id != null && id.equals(((UuidEntity) other).getId());
  }

  @Override
  public int hashCode() {
    return Hibernate.getClass(this).hashCode();
  }
}
