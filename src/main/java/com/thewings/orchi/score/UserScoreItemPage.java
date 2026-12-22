package com.thewings.orchi.score;

import com.thewings.orchi.common.page.PageMeta;
import com.thewings.orchi.org.PartGroup;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;

/**
 * Page of {@link UserScoreItemResponse}.
 *
 * @param content the scores of the page, each with its owning group
 * @param page page metadata
 */
@Schema(name = "UserScoreItemPage")
public record UserScoreItemPage(List<UserScoreItemResponse> content, PageMeta page) {

  /**
   * Returns the response of a page of scores.
   *
   * @param page the scores
   * @param owners the owning group of every score of the page, by group ID
   */
  public static UserScoreItemPage of(Page<Score> page, Map<UUID, PartGroup> owners) {
    return new UserScoreItemPage(
        page.getContent().stream()
            .map(score -> UserScoreItemResponse.of(score, owners.get(score.getGroupId())))
            .toList(),
        PageMeta.of(page));
  }
}
