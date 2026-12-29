package org.example.loan.model;

import java.util.ArrayList;
import java.util.List;

/** A null field means that check has no result yet. */
public record CheckResults(Integer creditScore, Boolean identityVerified, Boolean fraudSuspected) {

    public List<Check> missing() {
        List<Check> missing = new ArrayList<>();
        if (creditScore == null) missing.add(Check.CREDIT);
        if (identityVerified == null) missing.add(Check.IDENTITY);
        if (fraudSuspected == null) missing.add(Check.FRAUD);
        return missing;
    }
}
