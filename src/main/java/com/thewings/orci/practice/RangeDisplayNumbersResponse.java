package com.thewings.orci.practice;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Schema {@code RangeDisplayNumbers}: display numbers of the first and last measure of a practice
 * range.
 *
 * @param start display number of the first measure
 * @param end display number of the last measure
 */
@Schema(name = "RangeDisplayNumbers")
public record RangeDisplayNumbersResponse(String start, String end) {}
