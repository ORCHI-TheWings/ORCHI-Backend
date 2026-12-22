package com.thewings.orchi.account;

/**
 * A user as one caller may see it: the whole {@link UserResponse} for the user themself, the {@link
 * UserSummaryResponse} for anyone else.
 */
public sealed interface UserView permits UserResponse, UserSummaryResponse {}
