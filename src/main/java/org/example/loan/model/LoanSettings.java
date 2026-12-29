package org.example.loan.model;

import java.time.Duration;

/** Passed in at start, so each loan keeps the timeouts it began with. */
public record LoanSettings(
        Duration documentsTimeout,
        Duration reviewTimeout,
        Duration fundingDeadline) {

    public static LoanSettings defaults() {
        return new LoanSettings(Duration.ofHours(20), Duration.ofHours(24), Duration.ofHours(48));
    }
}
