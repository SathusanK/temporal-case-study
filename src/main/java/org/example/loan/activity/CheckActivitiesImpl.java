package org.example.loan.activity;

import org.example.loan.provider.MockCheckProviders;

public class CheckActivitiesImpl implements CheckActivities {

    private final MockCheckProviders providers;

    public CheckActivitiesImpl(MockCheckProviders providers) {
        this.providers = providers;
    }

    @Override
    public int fetchCreditScore(String applicantName) {
        return providers.creditScore(applicantName);
    }

    @Override
    public boolean verifyIdentity(String applicantName) {
        return providers.identityVerified(applicantName);
    }

    @Override
    public boolean detectFraud(String applicantName) {
        return providers.fraudSuspected(applicantName);
    }
}
