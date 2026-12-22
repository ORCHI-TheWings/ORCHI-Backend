package com.thewings.orchi.score.job;

import com.thewings.orchi.common.page.PageMeta;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.data.domain.Page;

/**
 * Page of {@link ProcessingJobResponse}.
 *
 * @param content jobs on this page
 * @param page page metadata
 */
@Schema(name = "ProcessingJobPage")
public record ProcessingJobPage(List<ProcessingJobResponse> content, PageMeta page) {

  /** Returns the response of a page of mapped processing jobs. */
  public static ProcessingJobPage of(Page<ProcessingJobResponse> page) {
    return new ProcessingJobPage(page.getContent(), PageMeta.of(page));
  }
}
