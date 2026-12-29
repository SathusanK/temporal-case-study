package org.example.loan.model;

import java.util.List;

/** requestedDocuments is only used with NEEDS_INFO. */
public record ReviewDecision(
        int round,
        Outcome outcome,
        String reviewer,
        String note,
        List<String> requestedDocuments) {

    public enum Outcome { APPROVE, DECLINE, NEEDS_INFO, RETRY_CHECKS }
}
