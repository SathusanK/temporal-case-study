package org.example.loan.model;

import java.time.Duration;
import java.util.List;

/**
 * Answer to the status query, and the workflow's final result.
 * applicantWaitTime covers finished waits; a wait still in progress is added when it ends.
 */
public record LoanStatus(
        String applicationId,
        LoanState state,
        int reviewRound,
        ReasonCode declineReason,
        boolean fundingDeadlineMissed,
        Duration applicantWaitTime,
        List<AuditEntry> history) {
}
