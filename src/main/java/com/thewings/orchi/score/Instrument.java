package com.thewings.orchi.score;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;

/** Instrument reference data. Rows are seeded by the database migration, not created by the API. */
@Entity
@Table(name = "instrument")
@AttributeOverride(name = "id", column = @Column(name = "instrument_id"))
public class Instrument extends UuidEntity {

  @Column(name = "name", nullable = false)
  private String name;

  /** For JPA. */
  protected Instrument() {}

  /**
   * Creates an instrument.
   *
   * @param name instrument name, unique
   */
  public Instrument(String name) {
    super(Ids.next());
    this.name = Objects.requireNonNull(name, "name");
  }

  public String getName() {
    return name;
  }
}
