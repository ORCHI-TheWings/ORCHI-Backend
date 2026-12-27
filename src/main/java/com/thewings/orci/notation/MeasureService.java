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
 * Measure reads ({@code /score-versions/{versionId}/measures} and {@code /measures/{measureId}}).
 * Measures change only through saving score edits.
 */
@Service
public class MeasureService {

  private final MeasureRepository measures;
  private final ScoreAccess scoreAccess;
  private final JsonPayloads jsonPayloads;

  MeasureService(MeasureRepository measures, ScoreAccess scoreAccess, JsonPayloads jsonPayloads) {
    this.measures = measures;
    this.scoreAccess = scoreAccess;
    this.jsonPayloads = jsonPayloads;
  }

  /**
   * Lists all measures of {@code versionId}, optionally filtered by {@code scorePartId}, ordered by
   * {@code playOrder} ascending ({@code VERSION_VIEWER(v)}).
   */
  @Transactional(readOnly = true)
  public List<MeasureResponse> listMeasures(UUID callerId, UUID versionId, UUID scorePartId) {
    scoreAccess.requireVersionViewer(callerId, versionId);
    List<Measure> found =
        scorePartId == null
            ? measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(versionId)
            : measures.findByVersionIdAndScorePartIdOrderByPlayOrderAscIdAsc(
                versionId, scorePartId);
    return found.stream().map(measure -> MeasureResponse.of(measure, jsonPayloads)).toList();
  }

  /** Returns one measure ({@code VERSION_VIEWER(v)}). */
  @Transactional(readOnly = true)
  public MeasureResponse getMeasure(UUID callerId, UUID measureId) {
    Measure measure =
        measures.findById(measureId).orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireVersionViewer(callerId, measure.getVersionId());
    return MeasureResponse.of(measure, jsonPayloads);
  }
}
