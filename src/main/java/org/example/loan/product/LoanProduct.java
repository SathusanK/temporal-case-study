package org.example.loan.product;

import org.example.loan.model.CheckResults;
import org.example.loan.model.LoanApplication;
import org.example.loan.model.ReasonCode;

import java.util.List;

/**
 * All rules that differ between loan products.
 * Runs inside the workflow, so implementations must be pure: no I/O, clock or randomness.
 */
public interface LoanProduct {

    List<String> requiredDocuments();

    /** Product-specific decision, reached only when identity and fraud checks are clean. */
    Decision assess(LoanApplication application, CheckResults checks);

    /** Rules every product shares, so a new product cannot forget them. */
    default Decision underwrite(LoanApplication application, CheckResults checks) {
        if (checks.fraudSuspected()) {
            return Decision.decline(ReasonCode.FRAUD_SUSPECTED, "Fraud check flagged the applicant");
        }
        if (!checks.identityVerified()) {
            return Decision.decline(ReasonCode.IDENTITY_NOT_VERIFIED, "Identity could not be verified");
        }
        return assess(application, checks);
    }

    /** declineCode is set only for DECLINE. */
    record Decision(Outcome outcome, ReasonCode declineCode, String reason) {

        public enum Outcome { APPROVE, DECLINE, REVIEW }

        static Decision approve(String reason) {
            return new Decision(Outcome.APPROVE, null, reason);
        }

        static Decision decline(ReasonCode code, String reason) {
            return new Decision(Outcome.DECLINE, code, reason);
        }

        static Decision review(String reason) {
            return new Decision(Outcome.REVIEW, null, reason);
        }
    }
}
