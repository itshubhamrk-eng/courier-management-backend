package com.courier.modules.ewaybill.application.gsp;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class RetryScheduleTest {

    private static final Instant FIRST = Instant.parse("2026-12-21T10:00:00Z");

    @Test
    void waitsLongerEachTime() {
        Instant now = FIRST.plusSeconds(30);
        assertThat(RetrySchedule.next(FIRST, 0, now)).contains(now.plus(Duration.ofMinutes(5)));
        assertThat(RetrySchedule.next(FIRST, 1, now)).contains(now.plus(Duration.ofMinutes(15)));
        assertThat(RetrySchedule.next(FIRST, 2, now)).contains(now.plus(Duration.ofMinutes(60)));
        assertThat(RetrySchedule.next(FIRST, 3, now)).contains(now.plus(Duration.ofHours(3)));
        assertThat(RetrySchedule.next(FIRST, 9, now)).contains(now.plus(Duration.ofHours(3)));
    }

    @Test
    void stopsADayAfterTheFirstFailure() {
        assertThat(RetrySchedule.next(FIRST, 8, FIRST.plus(Duration.ofHours(21)))).isPresent();
        assertThat(RetrySchedule.next(FIRST, 8, FIRST.plus(Duration.ofHours(21)).plusSeconds(1))).isEmpty();
    }
}
