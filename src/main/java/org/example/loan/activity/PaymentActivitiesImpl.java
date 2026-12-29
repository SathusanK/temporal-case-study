package org.example.loan.activity;

import org.example.loan.provider.MockBank;

public class PaymentActivitiesImpl implements PaymentActivities {

    private final MockBank bank;

    public PaymentActivitiesImpl(MockBank bank) {
        this.bank = bank;
    }

    @Override
    public void disburse(String idempotencyKey, long amountCents) {
        bank.pay(idempotencyKey, amountCents);
    }

    @Override
    public boolean isPaid(String idempotencyKey) {
        return bank.isPaid(idempotencyKey);
    }
}
