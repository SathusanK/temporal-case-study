package org.example.loan.activity;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface PaymentActivities {

    /** Safe to retry: the bank pays at most once per idempotency key. */
    void disburse(String idempotencyKey, long amountCents);

    boolean isPaid(String idempotencyKey);
}
