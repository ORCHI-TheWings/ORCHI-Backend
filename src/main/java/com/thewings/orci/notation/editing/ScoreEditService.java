package com.thewings.orci.notation.editing;

import com.thewings.orci.common.error.ApiErrorCode;
import com.thewings.orci.common.error.DomainException;
import com.thewings.orci.common.error.HttpProblem;
import com.thewings.orci.common.id.Ids;
import com.thewings.orci.common.id.UuidEntity;
import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.notation.Annotation;
import com.thewings.orci.notation.AnnotationVisibility;
import com.thewings.orci.notation.ElementType;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MeasureRepository;
import com.thewings.orci.notation.MusicElement;
import com.thewings.orci.notation.MusicElementRepository;
import com.thewings.orci.notation.RecognitionStatus;
import com.thewings.orci.notation.annotation.AnnotationRepository;
import com.thewings.orci.notation.editing.ScoreEditSaveRequest.MeasureEdit;
import com.thewings.orci.notation.editing.ScoreEditSaveRequest.MusicElementAddition;
import com.thewings.orci.notation.editing.ScoreEditSaveRequest.MusicElementCorrection;
import com.thewings.orci.notation.editing.ScoreEditSaveRequest.SharedAnnotationAddition;
import com.thewings.orci.score.Readiness;
import com.thewings.orci.score.Score;
import com.thewings.orci.score.ScoreLock;
import com.thewings.orci.score.ScoreRepository;
import com.thewings.orci.score.ScoreVersion;
import com.thewings.orci.score.ScoreVersionReadiness;
import com.thewings.orci.score.ScoreVersionRepository;
import com.thewings.orci.score.VersionStatus;
import com.thewings.orci.score.access.ScoreAccess;
import com.thewings.orci.score.version.ScoreVersionCreateRequest;
import com.thewings.orci.score.version.ScoreVersionResponse;
import com.thewings.orci.score.version.ScoreVersionService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saves a whole set of score edits and activates the result in one transaction ({@code
 * /score-versions/{versionId}/save-edits}).
 *
 * <p>Edits of an {@code ACTIVE} version go to a new version derived from it; edits of a first
 * {@code DRAFT} go to that draft. Either way the edited version is published at once, and a failure
 * leaves nothing changed. {@link ScoreLock} is held from the first statement.
 */
@Service
public class ScoreEditService {

  private static final String USER_ADDED_KEY_PREFIX = "usr-";

  private final MeasureRepository measures;
  private final MusicElementRepository elements;
  private final AnnotationRepository annotations;
  private final ScoreRepository scores;
  private final ScoreVersionRepository versions;
  private final ScoreVersionService versionService;
  private final ScoreLock scoreLock;
  private final ScoreAccess scoreAccess;
  private final ScoreVersionReadiness readiness;
  private final JsonPayloads jsonPayloads;

  ScoreEditService(
      MeasureRepository measures,
      MusicElementRepository elements,
      AnnotationRepository annotations,
      ScoreRepository scores,
      ScoreVersionRepository versions,
      ScoreVersionService versionService,
      ScoreLock scoreLock,
      ScoreAccess scoreAccess,
      ScoreVersionReadiness readiness,
      JsonPayloads jsonPayloads) {
    this.measures = measures;
    this.elements = elements;
    this.annotations = annotations;
    this.scores = scores;
    this.versions = versions;
    this.versionService = versionService;
    this.scoreLock = scoreLock;
    this.scoreAccess = scoreAccess;
    this.readiness = readiness;
    this.jsonPayloads = jsonPayloads;
  }

  /**
   * Applies {@code request} to {@code versionId} and returns the resulting {@code ACTIVE} version
   * ({@code MANAGER(소유 그룹)}). An {@code ACTIVE} version without any edits is returned as it is.
   *
   * @throws DomainException in this order: {@code 404} when the version is outside the caller's
   *     view, {@code 403} when the caller does not manage it; {@code 409 STALE_BASE_VERSION} when
   *     its status is no longer {@code baseVersionStatus}; {@code 409 VERSION_NOT_READY} while
   *     recognition is in progress; {@code 400 INVALID_REFERENCE} when an ID does not belong to the
   *     version, is repeated, or names an annotation to delete that is not {@code SHARED}; {@code
   *     409 NOT_SYMBOL} when an element to delete is not a {@code SYMBOL}
   */
  @Transactional
  public ScoreVersionResponse saveScoreEdits(
      UUID callerId, UUID versionId, ScoreEditSaveRequest request) {
    ScoreVersion version = scoreLock.acquireVersion(versionId);
    Score score =
        scores
            .findById(version.getScoreId())
            .orElseThrow(() -> new DomainException(HttpProblem.NOT_FOUND));
    scoreAccess.requireVersionManager(callerId, version, score);
    if (version.getVersionStatus() != request.baseVersionStatus()) {
      throw staleBaseVersion(version.getScoreId());
    }
    if (readiness.readinessOf(version) == Readiness.RECOGNIZING) {
      throw new DomainException(ApiErrorCode.VERSION_NOT_READY);
    }
    if (version.isActive() && !request.hasEdits()) {
      return versionService.getScoreVersion(callerId, versionId);
    }

    boolean touchesElements =
        !request.musicElements().update().isEmpty() || !request.musicElements().delete().isEmpty();
    EditedRows base =
        new EditedRows(
            versionId,
            byId(measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(versionId)),
            touchesElements ? byId(elements.findByVersionId(versionId)) : Map.of());
    Map<UUID, Annotation> shared =
        byId(
            annotations.findByVersionIdAndVisibilityOrderByIdAsc(
                versionId, AnnotationVisibility.SHARED));
    requireValidReferences(request, base, shared);

    EditedRows target;
    if (version.isActive()) {
      target = derive(callerId, version, request.changeSummary(), base);
      Set<UUID> deleted = new HashSet<>(request.annotations().delete());
      carryOverShared(shared.values(), deleted, target);
    } else {
      target = base;
      if (request.changeSummary() != null) {
        version.updateChangeSummary(request.changeSummary());
      }
      annotations.deleteAll(request.annotations().delete().stream().map(shared::get).toList());
    }
    applyEdits(callerId, request, target);
    elements.flush();
    return versionService.publishScoreVersion(callerId, target.versionId());
  }

  private DomainException staleBaseVersion(UUID scoreId) {
    Map<String, Object> extensions = new LinkedHashMap<>();
    versions
        .findByScoreIdAndVersionStatus(scoreId, VersionStatus.ACTIVE)
        .ifPresent(
            active -> {
              if (active.getPublishedBy() != null) {
                extensions.put("publishedBy", active.getPublishedBy());
              }
              extensions.put("publishedAt", active.getStatusChangedAt());
            });
    return new DomainException(ApiErrorCode.STALE_BASE_VERSION, extensions);
  }

  private static void requireValidReferences(
      ScoreEditSaveRequest request, EditedRows base, Map<UUID, Annotation> shared) {
    Set<UUID> measureIds = base.measures().keySet();
    requireDistinctKnown(
        request.measures().stream().map(MeasureEdit::measureId).toList(), measureIds);
    for (MusicElementAddition addition : request.musicElements().create()) {
      requireKnown(addition.measureId(), measureIds);
    }
    List<UUID> elementIds = new ArrayList<>(request.musicElements().delete());
    for (MusicElementCorrection correction : request.musicElements().update()) {
      elementIds.add(correction.elementId());
    }
    requireDistinctKnown(elementIds, base.elements().keySet());
    for (SharedAnnotationAddition addition : request.annotations().create()) {
      if (addition.measureId() != null) {
        requireKnown(addition.measureId(), measureIds);
      }
    }
    requireDistinctKnown(request.annotations().delete(), shared.keySet());

    for (UUID elementId : request.musicElements().delete()) {
      if (base.elements().get(elementId).getElementType() != ElementType.SYMBOL) {
        throw new DomainException(ApiErrorCode.NOT_SYMBOL);
      }
    }
  }

  private static void requireDistinctKnown(List<UUID> ids, Set<UUID> known) {
    Set<UUID> seen = HashSet.newHashSet(ids.size());
    for (UUID id : ids) {
      requireKnown(id, known);
      if (!seen.add(id)) {
        throw new DomainException(ApiErrorCode.INVALID_REFERENCE);
      }
    }
  }

  private static void requireKnown(UUID id, Set<UUID> known) {
    if (!known.contains(id)) {
      throw new DomainException(ApiErrorCode.INVALID_REFERENCE);
    }
  }

  /**
   * Derives a draft from {@code version} and returns its rows keyed by the IDs of the {@code base}
   * rows they were copied from.
   */
  private EditedRows derive(
      UUID callerId, ScoreVersion version, String changeSummary, EditedRows base) {
    UUID derivedId =
        versionService
            .createScoreVersion(
                callerId,
                version.getScoreId(),
                new ScoreVersionCreateRequest(version.getId(), changeSummary))
            .versionId();

    Map<CopyKey, Measure> copiedMeasures = HashMap.newHashMap(base.measures().size());
    for (Measure copy : measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(derivedId)) {
      copiedMeasures.put(new CopyKey(copy.getScorePartId(), copy.getStableKey()), copy);
    }
    Map<UUID, Measure> measureByBaseId = HashMap.newHashMap(base.measures().size());
    for (Measure source : base.measures().values()) {
      measureByBaseId.put(
          source.getId(),
          copiedMeasures.get(new CopyKey(source.getScorePartId(), source.getStableKey())));
    }
    if (base.elements().isEmpty()) {
      return new EditedRows(derivedId, measureByBaseId, Map.of());
    }

    Map<CopyKey, MusicElement> copiedElements = HashMap.newHashMap(base.elements().size());
    for (MusicElement copy : elements.findByVersionId(derivedId)) {
      copiedElements.put(new CopyKey(copy.getMeasureId(), copy.getStableKey()), copy);
    }
    Map<UUID, MusicElement> elementByBaseId = HashMap.newHashMap(base.elements().size());
    for (MusicElement source : base.elements().values()) {
      UUID copiedMeasureId = measureByBaseId.get(source.getMeasureId()).getId();
      elementByBaseId.put(
          source.getId(), copiedElements.get(new CopyKey(copiedMeasureId, source.getStableKey())));
    }
    return new EditedRows(derivedId, measureByBaseId, elementByBaseId);
  }

  private void carryOverShared(
      Iterable<Annotation> shared, Set<UUID> deletedIds, EditedRows target) {
    List<Annotation> carriedOver = new ArrayList<>();
    for (Annotation source : shared) {
      if (deletedIds.contains(source.getId())) {
        continue;
      }
      UUID measureId =
          source.getMeasureId() == null
              ? null
              : target.measures().get(source.getMeasureId()).getId();
      carriedOver.add(source.carryOverTo(target.versionId(), measureId, source.isDetached()));
    }
    annotations.saveAll(carriedOver);
  }

  private void applyEdits(UUID callerId, ScoreEditSaveRequest request, EditedRows target) {
    for (MeasureEdit edit : request.measures()) {
      Measure measure = target.measures().get(edit.measureId());
      if (edit.isExcluded()) {
        measure.exclude();
      } else {
        measure.include();
      }
    }

    for (MusicElementCorrection correction : request.musicElements().update()) {
      String valuePayload =
          correction.valuePayload() == null ? null : jsonPayloads.write(correction.valuePayload());
      target
          .elements()
          .get(correction.elementId())
          .correct(correction.beatOffset(), correction.duration(), valuePayload);
    }
    elements.deleteAll(
        request.musicElements().delete().stream().map(target.elements()::get).toList());
    List<MusicElement> addedElements = new ArrayList<>(request.musicElements().create().size());
    for (MusicElementAddition addition : request.musicElements().create()) {
      addedElements.add(
          new MusicElement(
              target.measures().get(addition.measureId()).getId(),
              USER_ADDED_KEY_PREFIX + Ids.next(),
              ElementType.SYMBOL,
              addition.beatOffset(),
              addition.duration(),
              jsonPayloads.write(addition.valuePayload()),
              jsonPayloads.write(addition.sourcePosition()),
              RecognitionStatus.USER_ADDED));
    }
    elements.saveAll(addedElements);

    List<Annotation> addedAnnotations = new ArrayList<>(request.annotations().create().size());
    for (SharedAnnotationAddition addition : request.annotations().create()) {
      addedAnnotations.add(
          new Annotation(
              target.versionId(),
              callerId,
              addition.measureId() == null
                  ? null
                  : target.measures().get(addition.measureId()).getId(),
              jsonPayloads.write(addition.sourcePosition()),
              addition.annotationType(),
              jsonPayloads.write(addition.contentPayload()),
              AnnotationVisibility.SHARED));
    }
    annotations.saveAll(addedAnnotations);
  }

  private static <T extends UuidEntity> Map<UUID, T> byId(List<T> rows) {
    Map<UUID, T> byId = LinkedHashMap.newLinkedHashMap(rows.size());
    for (T row : rows) {
      byId.put(row.getId(), row);
    }
    return byId;
  }

  /**
   * Rows of the version receiving the edits, keyed by the IDs the request uses (those of the path
   * version). {@code elements} is empty when no existing element is edited.
   */
  private record EditedRows(
      UUID versionId, Map<UUID, Measure> measures, Map<UUID, MusicElement> elements) {}

  /** Identifies a copied row: its part or measure, and its stable key. */
  private record CopyKey(UUID ownerId, String stableKey) {}
}
