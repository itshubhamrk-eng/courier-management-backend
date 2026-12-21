package com.courier.modules.ewaybill.application.gsp;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** When to try again after the GSP or the government system could not be reached. */
final class RetrySchedule {

    private static final Duration[] FIRST_WAITS = {
            Duration.ofMinutes(5), Duration.ofMinutes(15), Duration.ofMinutes(60)};
    private static final Duration LATER = Duration.ofHours(3);
    private static final Duration GIVE_UP_AFTER = Duration.ofHours(24);

    private RetrySchedule() {
    }

    /**
     * @param autoRetries automatic retries already made since {@code firstFailedAt}
     * @return empty once a day has passed since the first failure: a person decides then
     */
    static Optional<Instant> next(Instant firstFailedAt, int autoRetries, Instant now) {
        Instant next = now.plus(autoRetries < FIRST_WAITS.length ? FIRST_WAITS[autoRetries] : LATER);
        return next.isAfter(firstFailedAt.plus(GIVE_UP_AFTER)) ? Optional.empty() : Optional.of(next);
    }
}
