package com.thewings.orci.practice;

import com.thewings.orci.common.page.PageMeta;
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

  /** Returns the response of {@code page}, whose sessions were mapped to {@code content}. */
  public static PracticeSessionPage of(
      Page<PracticeSession> page, List<PracticeSessionResponse> content) {
    return new PracticeSessionPage(content, PageMeta.of(page));
  }
}
