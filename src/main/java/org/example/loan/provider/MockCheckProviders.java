package org.example.loan.provider;

import org.example.loan.model.Check;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory credit, identity and fraud providers.
 * Words in the applicant's name pick the result: "lowscore", "borderline", "noid", "fraud".
 */
public class MockCheckProviders {

    private final Set<Check> down = ConcurrentHashMap.newKeySet();
    private final Map<Check, AtomicInteger> calls = new ConcurrentHashMap<>();

    public void startOutage(Check check) {
        down.add(check);
    }

    public void endOutage(Check check) {
        down.remove(check);
    }

    /** Calls received, including failed ones. */
    public int callCount(Check check) {
        return calls.containsKey(check) ? calls.get(check).get() : 0;
    }

    public int creditScore(String name) {
        receiveCall(Check.CREDIT);
        if (name.contains("lowscore")) return 500;
        if (name.contains("borderline")) return 650;
        return 720;
    }

    public boolean identityVerified(String name) {
        receiveCall(Check.IDENTITY);
        return !name.contains("noid");
    }

    public boolean fraudSuspected(String name) {
        receiveCall(Check.FRAUD);
        return name.contains("fraud");
    }

    private void receiveCall(Check check) {
        calls.putIfAbsent(check, new AtomicInteger());
        calls.get(check).incrementAndGet();
        if (down.contains(check)) {
            throw new IllegalStateException(check + " provider is down");
        }
    }
}
