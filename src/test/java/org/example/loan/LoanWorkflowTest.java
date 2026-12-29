package org.example.loan;

import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowStub;
import io.temporal.testing.TestWorkflowEnvironment;
import org.example.loan.model.AuditEntry;
import org.example.loan.model.Check;
import org.example.loan.model.LoanApplication;
import org.example.loan.model.LoanSettings;
import org.example.loan.model.LoanState;
import org.example.loan.model.LoanStatus;
import org.example.loan.model.ProductType;
import org.example.loan.model.ReasonCode;
import org.example.loan.model.ReviewDecision;
import org.example.loan.model.ReviewDecision.Outcome;
import org.example.loan.provider.MockBank;
import org.example.loan.provider.MockCheckProviders;
import org.example.loan.workflow.LoanWorkflow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.example.loan.model.LoanState.*;
import static org.junit.jupiter.api.Assertions.*;

/** Runs on Temporal's time-skipping server, so waits of days take milliseconds. */
@Timeout(60)
class LoanWorkflowTest {

    private static final List<String> ALL_DOCUMENTS = List.of("id", "payslip");
    private static final long SMALL = 10_000_00;
    private static final long NEEDS_REVIEW = 40_000_00;

    @TempDir
    Path tempDir; // a fresh folder per test, so tests never touch the real bank file

    private TestWorkflowEnvironment env;
    private MockCheckProviders providers;
    private MockBank bank;
    private LoanWorkflow loan;

    @BeforeEach
    void setUp() {
        env = TestWorkflowEnvironment.newInstance();
        providers = new MockCheckProviders();
        bank = new MockBank(bankFile());
        LoanWorker.register(env.newWorker(LoanWorker.TASK_QUEUE), providers, bank);
        env.start();
        loan = newStub();
    }

    @AfterEach
    void tearDown() {
        env.close();
    }

    @Test
    void happyPathIsFunded() {
        start(SMALL, ALL_DOCUMENTS);

        LoanStatus result = result();

        assertEquals(List.of(RECEIVED, VALIDATING, ENRICHING, UNDERWRITING, DISBURSING, FUNDED), path(result));
        assertEquals(1, bank.paymentCount());
        assertFalse(result.fundingDeadlineMissed());
    }

    @Test
    void approvedReviewIsFunded() {
        start(NEEDS_REVIEW, ALL_DOCUMENTS);
        waitFor(IN_REVIEW, 1);

        loan.submitReview(review(1, Outcome.APPROVE));

        LoanStatus result = result();
        assertEquals(FUNDED, result.state());
        AuditEntry approval = entryInto(result, DISBURSING);
        assertEquals("rita", approval.actor());
        assertEquals("test note", approval.reason());
    }

    @Test
    void overdueReviewIsEscalated() {
        start(NEEDS_REVIEW, ALL_DOCUMENTS);

        LoanStatus result = result();

        assertEquals(ESCALATED, result.state());
        assertEquals(0, bank.requestCount());
    }

    @Test
    void missingDocumentsAreDeclinedBeforeTheFundingDeadline() {
        start(SMALL, List.of("id"));

        LoanStatus result = result();

        assertEquals(DECLINED, result.state());
        assertEquals(ReasonCode.DOCUMENTS_NOT_RECEIVED, result.declineReason());
        assertAbout(Duration.ofHours(20), result.applicantWaitTime());
        assertFalse(result.fundingDeadlineMissed()); // declined after 20 hours, before the 48-hour deadline
    }

    @Test
    void missedFundingDeadlineIsFlaggedWithoutStoppingTheLoan() {
        // The funding deadline is shorter than the documents timeout, so it passes while the loan waits.
        LoanSettings settings = new LoanSettings(Duration.ofHours(20), Duration.ofHours(24), Duration.ofHours(1));
        start(ProductType.PERSONAL, SMALL, List.of("id"), settings);
        waitFor(AWAITING_DOCUMENTS, 0);
        assertFalse(loan.status().fundingDeadlineMissed());

        env.sleep(Duration.ofHours(2));

        LoanStatus waiting = loan.status();
        assertTrue(waiting.fundingDeadlineMissed());
        assertEquals(AWAITING_DOCUMENTS, waiting.state());

        loan.documentsReceived(List.of("payslip"));

        LoanStatus result = result();
        assertEquals(FUNDED, result.state());
        assertTrue(result.fundingDeadlineMissed());
        assertEquals(1, bank.paymentCount());
    }

    @Test
    void lateDocumentsResumeTheLoan() {
        start(SMALL, List.of());
        waitFor(AWAITING_DOCUMENTS, 0);
        env.sleep(Duration.ofHours(10));

        loan.documentsReceived(ALL_DOCUMENTS);

        LoanStatus result = result();
        assertEquals(FUNDED, result.state());
        assertAbout(Duration.ofHours(10), result.applicantWaitTime());
    }

    @Test
    void providerOutageGoesToReview() {
        providers.startOutage(Check.CREDIT);
        start(SMALL, ALL_DOCUMENTS);

        LoanStatus status = waitFor(IN_REVIEW, 1);

        assertEquals(4, providers.callCount(Check.CREDIT)); // retries are bounded
        assertTrue(entryInto(status, IN_REVIEW).reason().contains("CREDIT"));
    }

    @Test
    void approvalIsBlockedWhileACheckIsMissingAndDeadlineIsNotReset() {
        providers.startOutage(Check.FRAUD);
        start(SMALL, ALL_DOCUMENTS);
        waitFor(IN_REVIEW, 1);
        env.sleep(Duration.ofHours(20));

        loan.submitReview(review(1, Outcome.APPROVE));

        LoanStatus blocked = loan.status();
        assertEquals(IN_REVIEW, blocked.state());
        assertEquals(1, blocked.reviewRound());
        assertRefused(blocked, "no result from [FRAUD]");

        // Escalated 24 hours after the review began, not 24 hours after the refused approval.
        LoanStatus result = result();
        assertEquals(ESCALATED, result.state());
        Instant reviewBegan = entryInto(result, IN_REVIEW).at();
        assertAbout(Duration.ofHours(24), Duration.between(reviewBegan, entryInto(result, ESCALATED).at()));
        assertEquals(0, bank.requestCount());
    }

    @Test
    void retryChecksRunsOnlyTheMissingCheck() {
        providers.startOutage(Check.CREDIT);
        start(SMALL, ALL_DOCUMENTS);
        waitFor(IN_REVIEW, 1);
        providers.endOutage(Check.CREDIT);

        loan.submitReview(review(1, Outcome.RETRY_CHECKS));

        assertEquals(FUNDED, result().state());
        assertEquals(5, providers.callCount(Check.CREDIT)); // 4 failures, then 1 success
        assertEquals(1, providers.callCount(Check.IDENTITY));
        assertEquals(1, providers.callCount(Check.FRAUD));
    }

    @Test
    void staleReviewFromAnEarlierRoundIsIgnoredAndRecorded() {
        start(NEEDS_REVIEW, ALL_DOCUMENTS);
        waitFor(IN_REVIEW, 1);
        loan.submitReview(new ReviewDecision(1, Outcome.NEEDS_INFO, "rita", "Need more", List.of("bank-statement")));
        waitFor(AWAITING_DOCUMENTS, 1);
        loan.documentsReceived(List.of("bank-statement"));
        waitFor(IN_REVIEW, 2);

        loan.submitReview(review(1, Outcome.APPROVE));

        LoanStatus status = loan.status();
        assertEquals(IN_REVIEW, status.state());
        assertRefused(status, "it is for round 1, current round is 2");

        loan.submitReview(review(2, Outcome.APPROVE));
        assertEquals(FUNDED, result().state());
        assertEquals(1, providers.callCount(Check.CREDIT)); // result kept from the first pass
    }

    @Test
    void retriedDisbursementPaysOnce() {
        bank.failNext(1, MockBank.Fault.LOSE_RESPONSE);
        start(SMALL, ALL_DOCUMENTS);

        assertEquals(FUNDED, result().state());
        assertEquals(2, bank.requestCount());
        assertEquals(1, bank.paymentCount());
    }

    @Test
    void statusCheckConfirmsPaymentWhenRetriesRunOut() {
        bank.failNext(5, MockBank.Fault.LOSE_RESPONSE);
        start(SMALL, ALL_DOCUMENTS);

        LoanStatus result = result();

        assertEquals(FUNDED, result.state());
        assertEquals("Payment confirmed by status check", entryInto(result, FUNDED).reason());
        assertEquals(1, bank.paymentCount());
    }

    @Test
    void unclearPaymentIsEscalated() {
        bank.failNext(5, MockBank.Fault.DOWN);
        start(SMALL, ALL_DOCUMENTS);

        assertEquals(ESCALATED, result().state());
        assertEquals(0, bank.paymentCount());
    }

    @Test
    void bankRemembersPaymentsAfterARestart() {
        bank.pay("disburse-A1", SMALL);

        MockBank restarted = new MockBank(bankFile());
        restarted.pay("disburse-A1", SMALL);

        assertTrue(restarted.isPaid("disburse-A1"));
        assertEquals(1, restarted.paymentCount());
    }

    @Test
    void duplicateApplicationIsRejectedEvenAfterFunding() {
        start(SMALL, ALL_DOCUMENTS);
        result();

        loan = newStub();
        assertThrows(WorkflowExecutionAlreadyStarted.class, new Executable() {
            @Override
            public void execute() {
                start(SMALL, ALL_DOCUMENTS);
            }
        });
    }

    @Test
    void autoLoanUsesItsOwnRules() {
        // A personal loan of this size would need a review; an auto loan needs one more document.
        start(ProductType.AUTO, NEEDS_REVIEW, ALL_DOCUMENTS);
        LoanStatus waiting = waitFor(AWAITING_DOCUMENTS, 0);
        assertTrue(entryInto(waiting, AWAITING_DOCUMENTS).reason().contains("purchase-agreement"));

        loan.documentsReceived(List.of("purchase-agreement"));

        assertEquals(FUNDED, result().state());
    }

    // ---- Helpers ----

    private Path bankFile() {
        return tempDir.resolve("bank.csv");
    }

    private LoanWorkflow newStub() {
        return env.getWorkflowClient().newWorkflowStub(LoanWorkflow.class, LoanStarter.options("A1"));
    }

    private void start(long amountCents, List<String> documents) {
        start(ProductType.PERSONAL, amountCents, documents);
    }

    private void start(ProductType product, long amountCents, List<String> documents) {
        start(product, amountCents, documents, LoanSettings.defaults());
    }

    private void start(ProductType product, long amountCents, List<String> documents, LoanSettings settings) {
        LoanApplication application = new LoanApplication("A1", product, "Ada", amountCents, documents);
        WorkflowStub.fromTyped(loan).start(application, settings);
    }

    /** Waits for the end of the workflow, skipping over idle time. */
    private LoanStatus result() {
        return WorkflowStub.fromTyped(loan).getResult(LoanStatus.class);
    }

    /** Moves test time forward one second at a time until the loan reaches the state. */
    private LoanStatus waitFor(LoanState state, int round) {
        for (int i = 0; i < 60; i++) {
            LoanStatus status = loan.status();
            if (status.state() == state && status.reviewRound() == round) {
                return status;
            }
            env.sleep(Duration.ofSeconds(1));
        }
        return fail("Never reached " + state + ", round " + round + ": " + loan.status());
    }

    private static ReviewDecision review(int round, Outcome outcome) {
        return new ReviewDecision(round, outcome, "rita", "test note", List.of());
    }

    private static List<LoanState> path(LoanStatus status) {
        List<LoanState> states = new ArrayList<>();
        for (AuditEntry entry : status.history()) {
            states.add(entry.to());
        }
        return states;
    }

    /** First time the loan entered the state. */
    private static AuditEntry entryInto(LoanStatus status, LoanState state) {
        for (AuditEntry entry : status.history()) {
            if (entry.to() == state) {
                return entry;
            }
        }
        return fail("Never entered " + state);
    }

    private static void assertRefused(LoanStatus status, String expectedReason) {
        AuditEntry last = status.history().getLast();
        assertEquals(last.from(), last.to());
        assertEquals("rita", last.actor());
        assertTrue(last.reason().contains(expectedReason), last.reason());
    }

    private static void assertAbout(Duration expected, Duration actual) {
        Duration difference = actual.minus(expected).abs();
        assertTrue(difference.compareTo(Duration.ofMinutes(1)) < 0, "Expected about " + expected + ", got " + actual);
    }
}
