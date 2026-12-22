package com.thewings.orchi.org.announcement;

import com.thewings.orchi.common.page.PageMeta;
import com.thewings.orchi.org.Announcement;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.data.domain.Page;

/**
 * Page of {@link AnnouncementResponse}.
 *
 * @param content the announcements of the page
 * @param page page metadata
 */
@Schema(name = "AnnouncementPage")
public record AnnouncementPage(List<AnnouncementResponse> content, PageMeta page) {

  /** Returns the response of a page of announcements. */
  public static AnnouncementPage of(Page<Announcement> page) {
    return new AnnouncementPage(
        page.getContent().stream().map(AnnouncementResponse::of).toList(), PageMeta.of(page));
  }
}
