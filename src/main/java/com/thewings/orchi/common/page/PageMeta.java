package com.thewings.orchi.common.page;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Page;

/**
 * The {@code page} member of a page response {@code {content, page}}.
 *
 * <p>Same structure as the {@code VIA_DTO} form of Spring Data's {@code PagedModel}. A page
 * response is a record with exactly two components, {@code content} and {@code page}, named after
 * its schema, for example {@code UserSummaryPage(List<UserSummaryResponse> content, PageMeta
 * page)}.
 *
 * @param number zero-based page number
 * @param size page size
 * @param totalElements number of items on all pages
 * @param totalPages number of pages
 */
@Schema(name = "PageMeta")
public record PageMeta(int number, int size, long totalElements, int totalPages) {

  /** Returns the metadata of {@code page}. */
  public static PageMeta of(Page<?> page) {
    return new PageMeta(
        page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
  }
}
