package org.example.loan.model;

import java.time.Instant;

/** One audit line. If from equals to, something was recorded without changing state. */
public record AuditEntry(Instant at, LoanState from, LoanState to, String actor, String reason) {
}
