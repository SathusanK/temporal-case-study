package org.example.loan.activity;

import io.temporal.activity.ActivityInterface;

/** Each method is a separate Temporal activity, with its own timeout and retries. */
@ActivityInterface
public interface CheckActivities {

    int fetchCreditScore(String applicantName);

    boolean verifyIdentity(String applicantName);

    boolean detectFraud(String applicantName);
}
