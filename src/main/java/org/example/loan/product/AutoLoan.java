package org.example.loan.product;

import org.example.loan.model.CheckResults;
import org.example.loan.model.LoanApplication;
import org.example.loan.model.ReasonCode;

import java.util.List;

/** Minimal second product: different documents and rules, no workflow changes. */
class AutoLoan implements LoanProduct {

    private static final int MIN_SCORE = 560;

    @Override
    public List<String> requiredDocuments() {
        return List.of("id", "payslip", "purchase-agreement");
    }

    @Override
    public Decision assess(LoanApplication application, CheckResults checks) {
        if (checks.creditScore() < MIN_SCORE) {
            return Decision.decline(ReasonCode.LOW_CREDIT_SCORE, "Score is below " + MIN_SCORE);
        }
        return Decision.approve("Meets auto loan rules");
    }
}
