package org.example.loan.model;

public enum LoanState {
    // Working
    RECEIVED, VALIDATING, ENRICHING, UNDERWRITING, DISBURSING,
    // Paused, waiting for a person
    AWAITING_DOCUMENTS, IN_REVIEW,
    // End
    FUNDED, DECLINED, ESCALATED
}
