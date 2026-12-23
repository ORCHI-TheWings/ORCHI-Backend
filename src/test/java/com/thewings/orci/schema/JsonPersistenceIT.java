package com.thewings.orci.schema;

import static org.assertj.core.api.Assertions.assertThat;

import com.thewings.orci.common.json.JsonPayloads;
import com.thewings.orci.notation.ElementType;
import com.thewings.orci.notation.Measure;
import com.thewings.orci.notation.MusicElement;
import com.thewings.orci.notation.RecognitionStatus;
import com.thewings.orci.org.GroupKind;
import com.thewings.orci.org.PartGroup;
import com.thewings.orci.score.Score;
import com.thewings.orci.score.ScorePart;
import com.thewings.orci.score.ScoreVersion;
import com.thewings.orci.score.SourceType;
import com.thewings.orci.support.IntegrationTestBase;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** AT-04: JSON payloads round-trip through jsonb, and saving a new entity issues no SELECT. */
class JsonPersistenceIT extends IntegrationTestBase {

  private static final String PAYLOAD = "{\"a\":{\"b\":[1,2.5,\"가\"]},\"c\":null}";

  @Autowired EntityManager entityManager;

  @Autowired TransactionTemplate transactions;

  @Autowired ObjectMapper objectMapper;

  @Autowired JsonPayloads jsonPayloads;

  @Test
  void jsonRoundTripsAndInsertHasNoSelect() {
    UUID measureId = transactions.execute(status -> persistMeasure());
    MusicElement element =
        new MusicElement(
            measureId,
            "e-1",
            ElementType.NOTE,
            0.5,
            1.0,
            PAYLOAD,
            "{\"page\":1,\"x\":10.5,\"y\":20}",
            RecognitionStatus.RECOGNIZED);
    SimpleJpaRepository<MusicElement, UUID> elements =
        new SimpleJpaRepository<>(MusicElement.class, entityManager);

    List<String> statements =
        SqlCapture.capture(
            () -> transactions.executeWithoutResult(status -> elements.save(element)));

    assertThat(statements).hasSize(1);
    assertThat(statements.getFirst().toLowerCase(Locale.ROOT))
        .startsWith("insert into music_element");
    assertThat(statements)
        .noneMatch(sql -> sql.trim().toLowerCase(Locale.ROOT).startsWith("select"));

    MusicElement reloaded =
        transactions.execute(
            status -> {
              entityManager.clear();
              return entityManager.find(MusicElement.class, element.getId());
            });

    assertThat(reloaded).isNotNull();
    assertThat(objectMapper.readTree(reloaded.getValuePayload()))
        .isEqualTo(objectMapper.readTree(PAYLOAD));
    assertThat(jsonPayloads.read(reloaded.getValuePayload())).isEqualTo(jsonPayloads.read(PAYLOAD));
  }

  private UUID persistMeasure() {
    PartGroup group = new PartGroup("orchestra", GroupKind.ENSEMBLE, NOW);
    entityManager.persist(group);
    Score score = new Score(group.getId(), "title", "song", SourceType.UPLOADED);
    entityManager.persist(score);
    ScorePart part = new ScorePart(score.getId(), null, "1st");
    entityManager.persist(part);
    ScoreVersion version = new ScoreVersion(score.getId(), null, null, null, NOW);
    entityManager.persist(version);
    Measure measure = new Measure(version.getId(), part.getId(), "m-1", "1", 1);
    entityManager.persist(measure);
    return measure.getId();
  }
}
