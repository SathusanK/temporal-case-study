package org.example.loan.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.ActivityStub;
import io.temporal.workflow.Functions;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInit;
import org.example.loan.activity.PaymentActivities;
import org.example.loan.model.AuditEntry;
import org.example.loan.model.CheckResults;
import org.example.loan.model.LoanApplication;
import org.example.loan.model.LoanSettings;
import org.example.loan.model.LoanState;
import org.example.loan.model.LoanStatus;
import org.example.loan.model.ReasonCode;
import org.example.loan.model.ReviewDecision;
import org.example.loan.model.ReviewDecision.Outcome;
import org.example.loan.product.LoanProduct;
import org.example.loan.product.Products;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/** The loan state machine. It makes every decision; all outside calls are activities. */
public class LoanWorkflowImpl implements LoanWorkflow {

    private static final String SYSTEM = "system";
    private static final String APPLICANT = "applicant";

    private static final ActivityOptions CHECK_OPTIONS = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(10))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(1))
                    .setBackoffCoefficient(2)
                    .setMaximumAttempts(4)
                    .build())
            .build();

    private static final ActivityOptions PAYMENT_OPTIONS = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(15))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(2))
                    .setBackoffCoefficient(2)
                    .setMaximumAttempts(5)
                    .build())
            .build();

    /** Untyped, so checks can start in parallel. Activities are named after the CheckActivities methods. */
    private final ActivityStub checkActivities = Workflow.newUntypedActivityStub(CHECK_OPTIONS);
    private final PaymentActivities paymentActivities =
            Workflow.newActivityStub(PaymentActivities.class, PAYMENT_OPTIONS);

    private final LoanApplication application;
    private final LoanSettings settings;
    private final LoanProduct product;

    // TreeSet keeps a stable order, so replay always sees the same thing.
    private final Set<String> requiredDocuments;
    private final Set<String> receivedDocuments;
    private final List<AuditEntry> history = new ArrayList<>();

    private LoanState state = LoanState.RECEIVED;
    private Instant stateSince = now();
    private CheckResults checks = new CheckResults(null, null, null);
    private int reviewRound = 0;
    private ReviewDecision acceptedReview;
    private ReasonCode declineReason;
    private boolean fundingDeadlineMissed = false;
    private Duration applicantWaitTime = Duration.ZERO;

    /** Runs before any signal handler, so a very early signal finds the fields ready. */
    @WorkflowInit
    public LoanWorkflowImpl(LoanApplication application, LoanSettings settings) {
        this.application = application;
        this.settings = settings;
        this.product = Products.forType(application.product());
        this.requiredDocuments = new TreeSet<>(product.requiredDocuments());
        this.receivedDocuments = new TreeSet<>(application.documents());
    }

    @Override
    public LoanStatus process(LoanApplication application, LoanSettings settings) {
        record(state, APPLICANT, "Application received");
        startFundingClock();

        while (true) {
            switch (state) {
                case RECEIVED:
                    moveTo(LoanState.VALIDATING, SYSTEM, "Validation started");
                    break;
                case VALIDATING:
                    validate();
                    break;
                case AWAITING_DOCUMENTS:
                    awaitDocuments();
                    break;
                case ENRICHING:
                    enrich();
                    break;
                case UNDERWRITING:
                    underwrite();
                    break;
                case IN_REVIEW:
                    awaitReview();
                    break;
                case DISBURSING:
                    disburse();
                    break;
                case FUNDED, DECLINED, ESCALATED:
                    return status();
            }
        }
    }

    // ---- Signals and query ----

    @Override
    public void documentsReceived(List<String> documents) {
        receivedDocuments.addAll(documents);
    }

    /** Refused decisions are recorded here and never wake awaitReview, so its deadline keeps running. */
    @Override
    public void submitReview(ReviewDecision decision) {
        String problem = findProblem(decision);
        if (problem == null) {
            acceptedReview = decision;
        } else {
            record(state, decision.reviewer(), decision.outcome() + " not accepted: " + problem);
        }
    }

    @Override
    public LoanStatus status() {
        return new LoanStatus(application.applicationId(), state, reviewRound, declineReason,
                fundingDeadlineMissed, applicantWaitTime, List.copyOf(history));
    }

    // ---- One method per state ----

    private void validate() {
        if (missingDocuments().isEmpty()) {
            moveTo(LoanState.ENRICHING, SYSTEM, "All documents present");
        } else {
            moveTo(LoanState.AWAITING_DOCUMENTS, SYSTEM, "Missing documents: " + missingDocuments());
        }
    }

    private void awaitDocuments() {
        Workflow.await(settings.documentsTimeout(), new Supplier<Boolean>() {
            @Override
            public Boolean get() {
                return missingDocuments().isEmpty();
            }
        });

        if (missingDocuments().isEmpty()) {
            moveTo(LoanState.VALIDATING, APPLICANT, "Documents received");
        } else {
            decline(ReasonCode.DOCUMENTS_NOT_RECEIVED, SYSTEM, "Never received: " + missingDocuments());
        }
    }

    /** Runs the checks that have no result yet, in parallel. */
    private void enrich() {
        String name = application.applicantName();

        Promise<Integer> credit = checks.creditScore() != null
                ? Workflow.newPromise(checks.creditScore())
                : checkActivities.executeAsync("FetchCreditScore", Integer.class, name);
        Promise<Boolean> identity = checks.identityVerified() != null
                ? Workflow.newPromise(checks.identityVerified())
                : checkActivities.executeAsync("VerifyIdentity", Boolean.class, name);
        Promise<Boolean> fraud = checks.fraudSuspected() != null
                ? Workflow.newPromise(checks.fraudSuspected())
                : checkActivities.executeAsync("DetectFraud", Boolean.class, name);

        checks = new CheckResults(resultOrNull(credit), resultOrNull(identity), resultOrNull(fraud));

        if (checks.missing().isEmpty()) {
            moveTo(LoanState.UNDERWRITING, SYSTEM, "All checks complete");
        } else {
            startReview("No result after retries from: " + checks.missing());
        }
    }

    private void underwrite() {
        LoanProduct.Decision decision = product.underwrite(application, checks);
        switch (decision.outcome()) {
            case APPROVE:
                moveTo(LoanState.DISBURSING, SYSTEM, decision.reason());
                break;
            case DECLINE:
                decline(decision.declineCode(), SYSTEM, decision.reason());
                break;
            case REVIEW:
                startReview(decision.reason());
                break;
        }
    }

    private void awaitReview() {
        Workflow.await(settings.reviewTimeout(), new Supplier<Boolean>() {
            @Override
            public Boolean get() {
                return acceptedReview != null;
            }
        });

        if (acceptedReview == null) {
            moveTo(LoanState.ESCALATED, SYSTEM, "Review overdue");
            return;
        }
        String reviewer = acceptedReview.reviewer();
        String note = acceptedReview.note();
        switch (acceptedReview.outcome()) {
            case APPROVE:
                moveTo(LoanState.DISBURSING, reviewer, note);
                break;
            case DECLINE:
                decline(ReasonCode.REVIEWER_DECLINED, reviewer, note);
                break;
            case RETRY_CHECKS:
                moveTo(LoanState.ENRICHING, reviewer, note);
                break;
            case NEEDS_INFO:
                List<String> requested = acceptedReview.requestedDocuments();
                requiredDocuments.addAll(requested);
                receivedDocuments.removeAll(requested); // ask for a fresh copy
                moveTo(LoanState.AWAITING_DOCUMENTS, reviewer, note + " " + requested);
                break;
        }
    }

    private void disburse() {
        // Same loan, same key: however often this is retried, the bank pays once.
        String idempotencyKey = "disburse-" + application.applicationId();
        try {
            paymentActivities.disburse(idempotencyKey, application.amountCents());
            moveTo(LoanState.FUNDED, SYSTEM, "Payment confirmed");
        } catch (ActivityFailure retriesExhausted) {
            // An error does not prove that no money moved, so ask the bank.
            if (paymentConfirmed(idempotencyKey)) {
                moveTo(LoanState.FUNDED, SYSTEM, "Payment confirmed by status check");
            } else {
                moveTo(LoanState.ESCALATED, SYSTEM, "Payment outcome unclear, key " + idempotencyKey);
            }
        }
    }

    // ---- Helpers ----

    /** Flags a missed deadline in the background. It never pauses and never changes the state. */
    private void startFundingClock() {
        Workflow.newTimer(settings.fundingDeadline()).thenApply(new Functions.Func1<Void, Void>() {
            @Override
            public Void apply(Void timerResult) {
                fundingDeadlineMissed = true;
                record(state, SYSTEM, "Funding deadline missed");
                return null;
            }
        });
    }

    private void startReview(String reason) {
        reviewRound++;
        acceptedReview = null;
        moveTo(LoanState.IN_REVIEW, SYSTEM, reason);
    }

    /** Returns why a review decision can't be accepted, or null if it can. */
    private String findProblem(ReviewDecision decision) {
        if (state != LoanState.IN_REVIEW) {
            return "loan is not in review";
        }
        if (decision.round() != reviewRound) {
            return "it is for round " + decision.round() + ", current round is " + reviewRound;
        }
        if (acceptedReview != null) {
            return "this round already has a decision";
        }
        if (decision.outcome() == Outcome.APPROVE && !checks.missing().isEmpty()) {
            return "no result from " + checks.missing();
        }
        if (decision.outcome() == Outcome.NEEDS_INFO && decision.requestedDocuments().isEmpty()) {
            return "no documents were named";
        }
        return null;
    }

    private Set<String> missingDocuments() {
        Set<String> missing = new TreeSet<>(requiredDocuments);
        missing.removeAll(receivedDocuments);
        return missing;
    }

    private static <T> T resultOrNull(Promise<T> check) {
        try {
            return check.get();
        } catch (ActivityFailure retriesExhausted) {
            return null;
        }
    }

    private boolean paymentConfirmed(String idempotencyKey) {
        try {
            return paymentActivities.isPaid(idempotencyKey);
        } catch (ActivityFailure retriesExhausted) {
            return false;
        }
    }

    private void decline(ReasonCode code, String actor, String reason) {
        declineReason = code;
        moveTo(LoanState.DECLINED, actor, reason);
    }

    /** The only place the state changes, so no transition can skip the audit history. */
    private void moveTo(LoanState next, String actor, String reason) {
        if (state == LoanState.AWAITING_DOCUMENTS) {
            applicantWaitTime = applicantWaitTime.plus(Duration.between(stateSince, now()));
        }
        record(next, actor, reason);
        state = next;
        stateSince = now();
    }

    private void record(LoanState to, String actor, String reason) {
        history.add(new AuditEntry(now(), state, to, actor, reason));
    }

    /** Workflow time, not the system clock: replay must see the same value. */
    private static Instant now() {
        return Instant.ofEpochMilli(Workflow.currentTimeMillis());
    }
}
