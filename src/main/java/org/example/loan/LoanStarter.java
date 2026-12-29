package org.example.loan;

import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import io.temporal.serviceclient.WorkflowServiceStubs;
import org.example.loan.model.AuditEntry;
import org.example.loan.model.LoanApplication;
import org.example.loan.model.LoanSettings;
import org.example.loan.model.LoanStatus;
import org.example.loan.model.ProductType;
import org.example.loan.model.ReviewDecision;
import org.example.loan.workflow.LoanWorkflow;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/** Command line client: start, documents, review, status. */
public class LoanStarter {

    private static final String USAGE = """
            start     <applicationId> <PERSONAL|AUTO> <dollars> <name> <doc,doc|none> [--fast]
            documents <applicationId> <doc,doc>
            review    <applicationId> <round> <APPROVE|DECLINE|NEEDS_INFO|RETRY_CHECKS> <reviewer> [doc,doc]
            status    <applicationId>""";

    /** For demos: short enough to watch a deadline pass. */
    private static final LoanSettings FAST =
            new LoanSettings(Duration.ofMinutes(2), Duration.ofMinutes(2), Duration.ofMinutes(1));

    static void main(String[] args) {
        if (args.length < 2) {
            System.out.println(USAGE);
            return;
        }
        WorkflowServiceStubs service = WorkflowServiceStubs.newLocalServiceStubs();
        try {
            run(WorkflowClient.newInstance(service), args);
        } catch (WorkflowExecutionAlreadyStarted e) {
            System.out.println("Refused: application " + args[1] + " was already submitted");
        } catch (WorkflowNotFoundException e) {
            System.out.println("No such loan, or it has already finished: " + args[1]);
        } catch (IllegalArgumentException | ArithmeticException | ArrayIndexOutOfBoundsException e) {
            System.out.println("Invalid command: " + e.getMessage() + "\n" + USAGE);
        } finally {
            service.shutdown();
        }
    }

    private static void run(WorkflowClient client, String[] args) {
        String applicationId = args[1];
        switch (args[0]) {
            case "start":
                LoanApplication application = new LoanApplication(applicationId,
                        ProductType.valueOf(args[2]), args[4], toCents(args[3]), toList(args[5]));
                boolean fast = args.length > 6 && args[6].equals("--fast");
                LoanWorkflow loan = client.newWorkflowStub(LoanWorkflow.class, options(applicationId));
                WorkflowStub.fromTyped(loan).start(application, fast ? FAST : LoanSettings.defaults());
                System.out.println("Started " + workflowId(applicationId));
                break;
            case "documents":
                existing(client, applicationId).documentsReceived(toList(args[2]));
                System.out.println("Documents sent");
                break;
            case "review":
                ReviewDecision.Outcome outcome = ReviewDecision.Outcome.valueOf(args[3]);
                List<String> documents = args.length > 5 ? toList(args[5]) : List.of();
                existing(client, applicationId).submitReview(new ReviewDecision(
                        Integer.parseInt(args[2]), outcome, args[4], "Reviewer chose " + outcome, documents));
                System.out.println("Decision sent. Run status to see whether it was accepted.");
                break;
            case "status":
                print(existing(client, applicationId).status());
                break;
            default:
                System.out.println(USAGE);
        }
    }

    static String workflowId(String applicationId) {
        return "loan-" + applicationId;
    }

    /** Shared with the tests. REJECT_DUPLICATE also blocks an ID whose loan has already finished. */
    static WorkflowOptions options(String applicationId) {
        return WorkflowOptions.newBuilder()
                .setWorkflowId(workflowId(applicationId))
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                .setTaskQueue(LoanWorker.TASK_QUEUE)
                .build();
    }

    private static LoanWorkflow existing(WorkflowClient client, String applicationId) {
        return client.newWorkflowStub(LoanWorkflow.class, workflowId(applicationId));
    }

    private static long toCents(String dollars) {
        long cents = new BigDecimal(dollars).movePointRight(2).longValueExact();
        if (cents <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        return cents;
    }

    private static List<String> toList(String commaSeparated) {
        return commaSeparated.equals("none") ? List.of() : Arrays.asList(commaSeparated.split(","));
    }

    private static void print(LoanStatus status) {
        System.out.println("State:                   " + status.state());
        System.out.println("Review round:            " + status.reviewRound());
        System.out.println("Decline reason:          " + status.declineReason());
        System.out.println("Funding deadline missed: " + status.fundingDeadlineMissed());
        System.out.println("Applicant wait (ended):  " + status.applicantWaitTime());
        System.out.println("History:");
        for (AuditEntry entry : status.history()) {
            System.out.printf("  %s  %s -> %s  [%s] %s%n",
                    entry.at(), entry.from(), entry.to(), entry.actor(), entry.reason());
        }
    }
}
