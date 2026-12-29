package org.example.loan.model;

import java.util.List;

/** Money is held in whole cents to avoid rounding errors. */
public record LoanApplication(
        String applicationId,
        ProductType product,
        String applicantName,
        long amountCents,
        List<String> documents) {
}
