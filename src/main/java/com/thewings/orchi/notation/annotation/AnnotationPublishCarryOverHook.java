package com.thewings.orchi.notation.annotation;

import com.thewings.orchi.notation.Annotation;
import com.thewings.orchi.notation.AnnotationVisibility;
import com.thewings.orchi.notation.Measure;
import com.thewings.orchi.notation.MeasureRepository;
import com.thewings.orchi.score.spi.VersionLifecycleHook;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Carries over all {@code PRIVATE} annotations from the superseded active version to the newly
 * published active version, matching linked measures by {@code (scorePartId, stableKey)} and
 * marking unmatched linked annotations as {@code detached} with {@code measureId = null} (E-16).
 *
 * <p>Runs inside the publish transaction while the owning score is locked.
 */
@Component
public class AnnotationPublishCarryOverHook implements VersionLifecycleHook {

  private final AnnotationRepository annotations;
  private final MeasureRepository measures;

  AnnotationPublishCarryOverHook(AnnotationRepository annotations, MeasureRepository measures) {
    this.annotations = annotations;
    this.measures = measures;
  }

  @Override
  public void onPublished(UUID previousActiveVersionIdOrNull, UUID publishedVersionId) {
    if (previousActiveVersionIdOrNull == null) {
      return;
    }
    List<Annotation> previousPrivate =
        annotations.findByVersionIdAndVisibilityOrderByIdAsc(
            previousActiveVersionIdOrNull, AnnotationVisibility.PRIVATE);
    if (previousPrivate.isEmpty()) {
      return;
    }

    List<Measure> previousMeasures =
        measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(
            previousActiveVersionIdOrNull);
    Map<UUID, MeasureKey> previousKeyByMeasureId = HashMap.newHashMap(previousMeasures.size());
    for (Measure measure : previousMeasures) {
      previousKeyByMeasureId.put(
          measure.getId(), new MeasureKey(measure.getScorePartId(), measure.getStableKey()));
    }

    List<Measure> targetMeasures =
        measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(publishedVersionId);
    Map<MeasureKey, UUID> targetMeasureIdByKey = HashMap.newHashMap(targetMeasures.size());
    for (Measure measure : targetMeasures) {
      targetMeasureIdByKey.put(
          new MeasureKey(measure.getScorePartId(), measure.getStableKey()), measure.getId());
    }

    List<Annotation> carriedOver = new ArrayList<>(previousPrivate.size());
    for (Annotation source : previousPrivate) {
      if (source.getMeasureId() == null) {
        carriedOver.add(source.carryOverTo(publishedVersionId, null, source.isDetached()));
      } else {
        MeasureKey key = previousKeyByMeasureId.get(source.getMeasureId());
        UUID targetMeasureId = key == null ? null : targetMeasureIdByKey.get(key);
        if (targetMeasureId != null) {
          carriedOver.add(source.carryOverTo(publishedVersionId, targetMeasureId, false));
        } else {
          carriedOver.add(source.carryOverTo(publishedVersionId, null, true));
        }
      }
    }
    annotations.saveAllAndFlush(carriedOver);
  }

  private record MeasureKey(UUID scorePartId, String stableKey) {}
}
