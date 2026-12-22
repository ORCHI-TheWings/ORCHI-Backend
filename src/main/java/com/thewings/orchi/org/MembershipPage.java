package com.thewings.orchi.org;

import com.thewings.orchi.common.page.PageMeta;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.data.domain.Page;

/**
 * Page of {@link MembershipResponse}.
 *
 * @param content the memberships of the page
 * @param page page metadata
 */
@Schema(name = "MembershipPage")
public record MembershipPage(List<MembershipResponse> content, PageMeta page) {

  /** Returns the response of a page of memberships. */
  public static MembershipPage of(Page<Membership> page) {
    return new MembershipPage(
        page.getContent().stream().map(MembershipResponse::of).toList(), PageMeta.of(page));
  }
}
