package com.thewings.orchi.score;

import com.thewings.orchi.common.page.PageMeta;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.data.domain.Page;

/**
 * Page of {@link ScoreResponse}.
 *
 * @param content the scores of the page
 * @param page page metadata
 */
@Schema(name = "ScorePage")
public record ScorePage(List<ScoreResponse> content, PageMeta page) {

  /** Returns the response of a page of scores. */
  public static ScorePage of(Page<Score> page) {
    return new ScorePage(
        page.getContent().stream().map(ScoreResponse::of).toList(), PageMeta.of(page));
  }
}
