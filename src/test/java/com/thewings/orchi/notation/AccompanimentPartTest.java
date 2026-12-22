package com.thewings.orchi.notation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.thewings.orchi.common.id.Ids;
import org.junit.jupiter.api.Test;

class AccompanimentPartTest {

  @Test
  void isAvailableExactlyWithAPlaybackRef() {
    assertThat(
            new AccompanimentPart(Ids.next(), Ids.next(), AvailabilityStatus.AVAILABLE, "acc/1.mid")
                .getPlaybackDataRef())
        .isEqualTo("acc/1.mid");
    assertThat(
            new AccompanimentPart(Ids.next(), Ids.next(), AvailabilityStatus.PENDING, null)
                .getPlaybackDataRef())
        .isNull();

    assertThatThrownBy(
            () -> new AccompanimentPart(Ids.next(), Ids.next(), AvailabilityStatus.AVAILABLE, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new AccompanimentPart(
                    Ids.next(), Ids.next(), AvailabilityStatus.UNAVAILABLE, "acc/1.mid"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
