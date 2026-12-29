package org.example.loan.product;

import org.example.loan.model.CheckResults;
import org.example.loan.model.LoanApplication;
import org.example.loan.model.ReasonCode;

import java.util.List;

class PersonalLoan implements LoanProduct {

    private static final int MIN_SCORE = 600;
    private static final int AUTO_APPROVE_SCORE = 680;
    private static final long AUTO_APPROVE_LIMIT_CENTS = 25_000_00;

    @Override
    public List<String> requiredDocuments() {
        return List.of("id", "payslip");
    }

    @Override
    public Decision assess(LoanApplication application, CheckResults checks) {
        if (checks.creditScore() < MIN_SCORE) {
            return Decision.decline(ReasonCode.LOW_CREDIT_SCORE, "Score is below " + MIN_SCORE);
        }
        if (checks.creditScore() < AUTO_APPROVE_SCORE) {
            return Decision.review("Borderline credit score");
        }
        if (application.amountCents() > AUTO_APPROVE_LIMIT_CENTS) {
            return Decision.review("Amount is above the automatic approval limit");
        }
        return Decision.approve("Meets personal loan rules");
    }
}
