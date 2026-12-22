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
 * Original file (PDF or page image) of a score version.
 *
 * <p>{@code fileUri} is the immutable final object key. Derived versions copy the rows of their
 * base version and therefore share the same objects.
 */
@Entity
@Table(name = "score_file")
@AttributeOverride(name = "id", column = @Column(name = "file_id"))
public class ScoreFile extends UuidEntity {

  @Column(name = "version_id", nullable = false)
  private UUID versionId;

  @Column(name = "file_uri", nullable = false)
  private String fileUri;

  @Enumerated(EnumType.STRING)
  @Column(name = "file_type", nullable = false)
  private FileType fileType;

  @Column(name = "file_order", nullable = false)
  private int fileOrder;

  /** For JPA. */
  protected ScoreFile() {}

  /**
   * Creates a file row.
   *
   * @param versionId version that uses the file
   * @param fileUri final object key
   * @param fileType kind of file
   * @param fileOrder position of the file within the version
   */
  public ScoreFile(UUID versionId, String fileUri, FileType fileType, int fileOrder) {
    super(Ids.next());
    this.versionId = Objects.requireNonNull(versionId, "versionId");
    this.fileUri = Objects.requireNonNull(fileUri, "fileUri");
    this.fileType = Objects.requireNonNull(fileType, "fileType");
    this.fileOrder = fileOrder;
  }

  public UUID getVersionId() {
    return versionId;
  }

  public String getFileUri() {
    return fileUri;
  }

  public FileType getFileType() {
    return fileType;
  }

  public int getFileOrder() {
    return fileOrder;
  }
}
