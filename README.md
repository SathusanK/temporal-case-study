# Loan disbursement workflow

A [Temporal](https://temporal.io) workflow that takes a loan from application to payout:

1. Collect the required documents, waiting for the applicant if any are missing.
2. Run credit, identity and fraud checks.
3. Approve, decline, or ask a human reviewer to decide.
4. Pay the money out exactly once, even if something crashes.

The check providers and the bank are mocks, so nothing leaves your machine.

## Setup

You need Java 27, Maven and the [Temporal CLI](https://docs.temporal.io/cli). Then run the tests, which don't need a
Temporal server:

```sh
mvn test
```

## Run your first loan

Open three terminals in the project folder. The commands in terminals 1 and 2 keep running and don't give you the prompt
back. That's expected: leave them open, and press Ctrl+C in each when you're finished.

**Terminal 1: Temporal server.** Its web UI is at http://localhost:8233.

```sh
temporal server start-dev
```

**Terminal 2: worker.** This is the process that runs the workflow. Wait for `Worker started`.

```sh
mvn -q compile exec:java -Dexec.mainClass=org.example.loan.LoanWorker
```

**Terminal 3: commands.** Define a `loan` shortcut, which lasts until you close the terminal:

```sh
loan() { mvn -q exec:java -Dexec.mainClass=org.example.loan.LoanStarter -Dexec.args="$*"; }
```

Submit a loan and look at it:

```sh
loan start A1 PERSONAL 10000 Ada id,payslip
loan status A1
```

The state should be `FUNDED`, followed by the history of how it got there. If it isn't there yet, run `status` again.

You can ignore the `SLF4J` and `sun.misc.Unsafe` warnings that every command prints.

## Things to try

Run the `loan` commands in terminal 3. Each application ID works only once, so pick a new one to repeat an example.

### Missing documents

Ben forgets the payslip, so the loan waits in `AWAITING_DOCUMENTS` until it arrives:

```sh
loan start B1 PERSONAL 10000 Ben id
loan status B1
loan documents B1 payslip
loan status B1
```

### Human review

Personal loans above $25,000 wait in `IN_REVIEW` for a person. Here `rita` approves review round 1:

```sh
loan start C1 PERSONAL 40000 Cy id,payslip
loan status C1
loan review C1 1 APPROVE rita
loan status C1
```

### Credit provider outage

Stop the worker in terminal 2 with Ctrl+C, then restart it with the credit provider down:

```sh
mvn -q compile exec:java -Dexec.mainClass=org.example.loan.LoanWorker -Dexec.args="--outage=CREDIT"
```

In terminal 3, start a loan. The worker retries the credit check for about 7 seconds, then hands the loan to a reviewer:

```sh
loan start D1 PERSONAL 10000 Di id,payslip
sleep 10
loan status D1
```

Try to approve it. The history shows that this was not accepted, because the credit result is missing:

```sh
loan review D1 1 APPROVE rita
loan status D1
```

Stop the worker and restart it without the outage:

```sh
mvn -q compile exec:java -Dexec.mainClass=org.example.loan.LoanWorker
```

Retry the checks. Only the credit check runs again, and the loan is then funded:

```sh
loan review D1 1 RETRY_CHECKS rita
sleep 5
loan status D1
```

### Crash during payment

Stop the worker, then restart it so that it dies right after the bank pays:

```sh
mvn -q compile exec:java -Dexec.mainClass=org.example.loan.LoanWorker -Dexec.args="--bank=CRASH"
```

In terminal 3, start a loan. The worker in terminal 2 exits by itself:

```sh
loan start E1 PERSONAL 10000 Eve id,payslip
```

Restart the worker normally:

```sh
mvn -q compile exec:java -Dexec.mainClass=org.example.loan.LoanWorker
```

Temporal notices the lost payment step after about 15 seconds and retries it. The loan ends up `FUNDED`, and the bank's
file has only one payment for `E1`:

```sh
sleep 20
loan status E1
cat data/mock-bank.csv
```

The file lists amounts in cents, so $10,000 appears as `1000000`.

## Reference

### Commands

Arguments in `[brackets]` are optional. Separate documents with commas and no spaces.

| Command | What it does |
|---|---|
| `loan start <id> <product> <dollars> <name> <documents> [--fast]` | Submits a loan. Use `none` for no documents. |
| `loan documents <id> <documents>` | Sends documents for a loan. |
| `loan review <id> <round> <decision> <reviewer> [documents]` | Sends a reviewer's decision. |
| `loan status <id>` | Shows the state, current review round and history. |

**Products**

- `PERSONAL` needs `id,payslip`.
- `AUTO` needs `id,payslip,purchase-agreement`.

**Review decisions**

- `APPROVE` pays the loan out. It is refused while a check result is missing.
- `DECLINE` declines the loan.
- `NEEDS_INFO` asks the applicant for the documents you list.
- `RETRY_CHECKS` runs the checks that have no result yet.

**Applicant names** can't contain spaces. Including one of these words changes the mock check results:

| Word in name | Result |
|---|---|
| `lowscore` | Declined for a low credit score |
| `borderline` | Personal loans go to review |
| `noid` | Declined because the identity check fails |
| `fraud` | Declined for suspected fraud |

### Time limits

| Limit | Default | With `--fast` | When it passes |
|---|---|---|---|
| Waiting for documents | 20 hours | 2 minutes | The loan is `DECLINED` |
| Waiting for review | 24 hours | 2 minutes | The loan is `ESCALATED` |
| Funding deadline | 48 hours | 1 minute | `status` shows it was missed; the loan carries on |

### Worker flags

Pass these in `-Dexec.args`, as in the examples above.

| Flag | Effect |
|---|---|
| `--outage=CREDIT` | That check always fails. Also accepts `IDENTITY` or `FRAUD`. |
| `--bank=CRASH` | The bank pays, then the worker dies. |
| `--bank=LOSE_RESPONSE` | The bank pays but reports an error. The loan is still `FUNDED`, after about 30 seconds of retries. |
| `--bank=DOWN` | The bank never pays, so the loan is `ESCALATED` after about 30 seconds of retries. |

### Start over

The dev server forgets its loans when it stops, but the mock bank keeps its payments in `data/`. To reuse application
IDs, stop the worker and the server, delete that folder, then start both again:

```sh
rm -rf data
```
