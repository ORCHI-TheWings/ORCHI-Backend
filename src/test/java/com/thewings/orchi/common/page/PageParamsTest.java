package com.thewings.orchi.common.page;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/** Paging parameters stay in a range whose row offset JPA can take. */
class PageParamsTest {

  @Test
  void boundsKeepTheOffsetWithinInt() {
    PageParams omitted = new PageParams(null, null);
    assertThat(omitted.page()).isEqualTo(0);
    assertThat(omitted.size()).isEqualTo(20);

    try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
      Validator validator = factory.getValidator();
      assertThat(validator.validate(new PageParams(PageParams.MAX_PAGE, PageParams.MAX_SIZE)))
          .isEmpty();
      assertThat(invalidProperties(validator, new PageParams(PageParams.MAX_PAGE + 1, 20)))
          .containsExactly("page");
      assertThat(invalidProperties(validator, new PageParams(-1, 20))).containsExactly("page");
      assertThat(invalidProperties(validator, new PageParams(0, PageParams.MAX_SIZE + 1)))
          .containsExactly("size");
      assertThat(invalidProperties(validator, new PageParams(0, 0))).containsExactly("size");
    }

    Pageable largest =
        new PageParams(PageParams.MAX_PAGE, PageParams.MAX_SIZE).toPageable(Sort.unsorted());
    assertThat(largest.getOffset()).isLessThanOrEqualTo(Integer.MAX_VALUE);
    assertThat(largest.getOffset() + largest.getPageSize())
        .as("the last row of the largest page")
        .isGreaterThan(Integer.MAX_VALUE - PageParams.MAX_SIZE);
  }

  private static List<String> invalidProperties(Validator validator, PageParams params) {
    return validator.validate(params).stream()
        .map(ConstraintViolation::getPropertyPath)
        .map(Object::toString)
        .toList();
  }
}
