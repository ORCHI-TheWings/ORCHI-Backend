package com.thewings.orchi.score;

import com.thewings.orchi.common.id.Ids;
import com.thewings.orchi.common.id.UuidEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;

/**
 * Score owned by a group.
 *
 * <p>A score has no status of its own: it is discarded when its owning group is discarded.
 */
@Entity
@Table(name = "score")
@AttributeOverride(name = "id", column = @Column(name = "score_id"))
public class Score extends UuidEntity {

  @Column(name = "group_id", nullable = false)
  private UUID groupId;

  @Column(name = "title", nullable = false)
  private String title;

  @Column(name = "song_title", nullable = false)
  private String songTitle;

  @Enumerated(EnumType.STRING)
  @Column(name = "source_type", nullable = false)
  private SourceType sourceType;

  /** For JPA. */
  protected Score() {}

  /**
   * Creates a score.
   *
   * @param groupId owning group
   * @param title score title
   * @param songTitle song title
   * @param sourceType origin of the score
   */
  public Score(UUID groupId, String title, String songTitle, SourceType sourceType) {
    super(Ids.next());
    this.groupId = Objects.requireNonNull(groupId, "groupId");
    this.title = Objects.requireNonNull(title, "title");
    this.songTitle = Objects.requireNonNull(songTitle, "songTitle");
    this.sourceType = Objects.requireNonNull(sourceType, "sourceType");
  }

  public UUID getGroupId() {
    return groupId;
  }

  public String getTitle() {
    return title;
  }

  public String getSongTitle() {
    return songTitle;
  }

  public SourceType getSourceType() {
    return sourceType;
  }

  /** Replaces the title. */
  public void rename(String title) {
    this.title = Objects.requireNonNull(title, "title");
  }

  /** Replaces the song title. */
  public void changeSongTitle(String songTitle) {
    this.songTitle = Objects.requireNonNull(songTitle, "songTitle");
  }
}
