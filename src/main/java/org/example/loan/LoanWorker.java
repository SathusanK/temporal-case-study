package org.example.loan;

import io.temporal.client.WorkflowClient;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactory;
import org.example.loan.activity.CheckActivitiesImpl;
import org.example.loan.activity.PaymentActivitiesImpl;
import org.example.loan.model.Check;
import org.example.loan.provider.MockBank;
import org.example.loan.provider.MockCheckProviders;
import org.example.loan.workflow.LoanWorkflowImpl;

import java.nio.file.Path;

/** Optional flags: --outage=CREDIT|IDENTITY|FRAUD and --bank=DOWN|LOSE_RESPONSE|CRASH */
public class LoanWorker {

    static final String TASK_QUEUE = "loans";

    static void main(String[] args) {
        MockCheckProviders providers = new MockCheckProviders();
        MockBank bank = new MockBank(Path.of("data", "mock-bank.csv"));

        for (String arg : args) {
            if (arg.startsWith("--outage=")) {
                providers.startOutage(Check.valueOf(arg.substring("--outage=".length())));
            } else if (arg.startsWith("--bank=")) {
                bank.failNext(Integer.MAX_VALUE, MockBank.Fault.valueOf(arg.substring("--bank=".length())));
            } else {
                throw new IllegalArgumentException("Unknown flag: " + arg);
            }
        }

        WorkflowClient client = WorkflowClient.newInstance(WorkflowServiceStubs.newLocalServiceStubs());
        WorkerFactory factory = WorkerFactory.newInstance(client);
        register(factory.newWorker(TASK_QUEUE), providers, bank);
        factory.start();
        System.out.println("Worker started on task queue '" + TASK_QUEUE + "'. Ctrl+C to stop.");
    }

    /** Shared with the tests, so they run the same setup. */
    static void register(Worker worker, MockCheckProviders providers, MockBank bank) {
        worker.registerWorkflowImplementationTypes(LoanWorkflowImpl.class);
        worker.registerActivitiesImplementations(
                new CheckActivitiesImpl(providers), new PaymentActivitiesImpl(bank));
    }
}
