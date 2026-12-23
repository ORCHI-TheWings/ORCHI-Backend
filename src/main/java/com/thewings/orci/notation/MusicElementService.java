package com.thewings.orci.notation;

import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.score.access.ScoreAccess;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Musical element reads ({@code /score-versions/{versionId}/music-elements} and {@code
 * /music-elements/{elementId}}). Elements change only through saving score edits.
 */
@Service
public class MusicElementService {

  private final MeasureRepository measures;
  private final MusicElementRepository elements;
  private final ScoreAccess scoreAccess;
  private final JsonPayloads jsonPayloads;

  MusicElementService(
      MeasureRepository measures,
      MusicElementRepository elements,
      ScoreAccess scoreAccess,
      JsonPayloads jsonPayloads) {
    this.measures = measures;
    this.elements = elements;
    this.scoreAccess = scoreAccess;
    this.jsonPayloads = jsonPayloads;
  }

  /**
   * Lists all elements belonging to {@code versionId}, optionally filtered by {@code scorePartId}
   * ({@code VERSION_VIEWER(v)}).
   */
  @Transactional(readOnly = true)
  public List<MusicElementResponse> listMusicElements(
      UUID callerId, UUID versionId, UUID scorePartId) {
    scoreAccess.requireVersionViewer(callerId, versionId);
    List<MusicElement> found =
        scorePartId == null
            ? elements.findByVersionId(versionId)
            : elements.findByVersionIdAndScorePartId(versionId, scorePartId);
    return found.stream().map(element -> MusicElementResponse.of(element, jsonPayloads)).toList();
  }

  /** Returns one element ({@code VERSION_VIEWER(v)}). */
  @Transactional(readOnly = true)
  public MusicElementResponse getMusicElement(UUID callerId, UUID elementId) {
    MusicElement element =
        elements.findById(elementId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    UUID versionId =
        measures
            .findVersionIdById(element.getMeasureId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireVersionViewer(callerId, versionId);
    return MusicElementResponse.of(element, jsonPayloads);
  }
}
