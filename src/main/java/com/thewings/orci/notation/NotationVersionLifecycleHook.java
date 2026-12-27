package com.thewings.orci.notation;

import com.thewings.orci.score.spi.VersionLifecycleHook;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Copies measures and musical elements from a base version into the version derived from it to hold
 * saved edits, running inside the saving transaction while the owning score is locked.
 */
@Component
public class NotationVersionLifecycleHook implements VersionLifecycleHook {

  private final MeasureRepository measures;
  private final MusicElementRepository elements;

  NotationVersionLifecycleHook(MeasureRepository measures, MusicElementRepository elements) {
    this.measures = measures;
    this.elements = elements;
  }

  @Override
  public void onDerived(UUID baseVersionId, UUID derivedVersionId) {
    List<Measure> baseMeasures =
        measures.findByVersionIdOrderByPlayOrderAscScorePartIdAscIdAsc(baseVersionId);
    if (baseMeasures.isEmpty()) {
      return;
    }

    Map<UUID, UUID> measureIdMap = HashMap.newHashMap(baseMeasures.size());
    List<Measure> copiedMeasures = new ArrayList<>(baseMeasures.size());
    for (Measure baseMeasure : baseMeasures) {
      Measure copy =
          new Measure(
              derivedVersionId,
              baseMeasure.getScorePartId(),
              baseMeasure.getStableKey(),
              baseMeasure.getDisplayNumber(),
              baseMeasure.getPlayOrder(),
              baseMeasure.getSourcePosition());
      if (baseMeasure.isExcluded()) {
        copy.exclude();
      }
      copiedMeasures.add(copy);
      measureIdMap.put(baseMeasure.getId(), copy.getId());
    }
    measures.saveAllAndFlush(copiedMeasures);

    List<MusicElement> baseElements = elements.findByVersionId(baseVersionId);
    if (baseElements.isEmpty()) {
      return;
    }

    List<MusicElement> copiedElements = new ArrayList<>(baseElements.size());
    for (MusicElement baseElement : baseElements) {
      UUID targetMeasureId = measureIdMap.get(baseElement.getMeasureId());
      copiedElements.add(
          new MusicElement(
              targetMeasureId,
              baseElement.getStableKey(),
              baseElement.getElementType(),
              baseElement.getBeatOffset(),
              baseElement.getDuration(),
              baseElement.getValuePayload(),
              baseElement.getSourcePosition(),
              baseElement.getRecognitionStatus()));
    }
    elements.saveAllAndFlush(copiedElements);
  }
}
