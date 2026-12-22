package com.thewings.orchi.score.version;

import com.thewings.orchi.common.page.PageMeta;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.data.domain.Page;

/**
 * Page of {@link ScoreVersionResponse}.
 *
 * @param content versions on this page
 * @param page page metadata
 */
@Schema(name = "ScoreVersionPage")
public record ScoreVersionPage(List<ScoreVersionResponse> content, PageMeta page) {

  /** Returns the response of a page of mapped versions. */
  public static ScoreVersionPage of(Page<ScoreVersionResponse> page) {
    return new ScoreVersionPage(page.getContent(), PageMeta.of(page));
  }
}
