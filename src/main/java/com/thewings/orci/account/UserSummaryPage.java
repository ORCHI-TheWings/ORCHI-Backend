package com.thewings.orci.account;

import com.thewings.orci.common.page.PageMeta;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * Page of {@link UserSummaryResponse}.
 *
 * @param content the users of the page
 * @param page page metadata
 */
@Schema(name = "UserSummaryPage")
public record UserSummaryPage(List<UserSummaryResponse> content, PageMeta page) {}
