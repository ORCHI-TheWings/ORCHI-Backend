package com.thewings.orchi.practice;

import com.thewings.orchi.common.page.PageMeta;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.data.domain.Page;

/**
 * Page of {@link PracticeSessionResponse}.
 *
 * @param content sessions on this page
 * @param page page metadata
 */
@Schema(name = "PracticeSessionPage")
public record PracticeSessionPage(List<PracticeSessionResponse> content, PageMeta page) {

  /** Returns the response of a page of mapped sessions. */
  public static PracticeSessionPage of(Page<PracticeSessionResponse> page) {
    return new PracticeSessionPage(page.getContent(), PageMeta.of(page));
  }
}
