package org.example.loan.provider;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;

/**
 * A bank that pays at most once per idempotency key.
 * Payments are kept in a small file ("key,cents" per line) so they survive a worker restart.
 */
public class MockBank {

    public enum Fault {
        /** Fails before paying. */
        DOWN,
        /** Pays, but the caller sees an error. */
        LOSE_RESPONSE,
        /** Pays, then kills the worker process before it can report back. */
        CRASH
    }

    private final Path file;
    private final Map<String, Long> payments = new HashMap<>();
    private Fault fault;
    private int faultsLeft;
    private int requestCount;

    public MockBank(Path file) {
        this.file = file;
        try {
            if (Files.exists(file)) {
                for (String line : Files.readAllLines(file)) {
                    int comma = line.lastIndexOf(',');
                    payments.put(line.substring(0, comma), Long.parseLong(line.substring(comma + 1)));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Applies the fault to the next payment requests. */
    public synchronized void failNext(int times, Fault fault) {
        this.fault = fault;
        this.faultsLeft = times;
    }

    public synchronized void pay(String idempotencyKey, long amountCents) {
        requestCount++;
        Fault current = faultsLeft > 0 ? fault : null;
        faultsLeft--;

        if (current == Fault.DOWN) {
            throw new IllegalStateException("Bank is down");
        }
        if (!payments.containsKey(idempotencyKey)) {
            save(idempotencyKey, amountCents);
            payments.put(idempotencyKey, amountCents);
        }
        if (current == Fault.LOSE_RESPONSE) {
            throw new IllegalStateException("Connection lost after the payment was sent");
        }
        if (current == Fault.CRASH) {
            Runtime.getRuntime().halt(1);
        }
    }

    public synchronized boolean isPaid(String idempotencyKey) {
        return payments.containsKey(idempotencyKey);
    }

    public synchronized int requestCount() {
        return requestCount;
    }

    public synchronized int paymentCount() {
        return payments.size();
    }

    private void save(String idempotencyKey, long amountCents) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, idempotencyKey + "," + amountCents + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
