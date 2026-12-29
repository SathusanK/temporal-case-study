package org.example.loan.model;

/** Why a loan was declined. */
public enum ReasonCode {
    DOCUMENTS_NOT_RECEIVED,
    IDENTITY_NOT_VERIFIED,
    FRAUD_SUSPECTED,
    LOW_CREDIT_SCORE,
    REVIEWER_DECLINED
}
