package org.example.loan.workflow;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import org.example.loan.model.LoanApplication;
import org.example.loan.model.LoanSettings;
import org.example.loan.model.LoanStatus;
import org.example.loan.model.ReviewDecision;

import java.util.List;

@WorkflowInterface
public interface LoanWorkflow {

    @WorkflowMethod
    LoanStatus process(LoanApplication application, LoanSettings settings);

    @SignalMethod
    void documentsReceived(List<String> documents);

    @SignalMethod
    void submitReview(ReviewDecision decision);

    @QueryMethod
    LoanStatus status();
}
