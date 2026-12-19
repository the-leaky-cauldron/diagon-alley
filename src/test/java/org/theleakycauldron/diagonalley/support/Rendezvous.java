package org.theleakycauldron.diagonalley.support;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Proof that a race really happened. Fake Stripe calls wait here until every racing request has arrived,
 * so all of them are past their first reads and about to write at the same moment.
 * If a request never arrives (for example because a lock kept it out), the others give up after
 * a few seconds and {@link #met()} says so; the test counts how many rounds met.
 */
public final class Rendezvous {

    private volatile CyclicBarrier barrier = new CyclicBarrier(1);
    private volatile AtomicBoolean met = new AtomicBoolean();

    /** Starts a round in which {@code parties} requests must arrive. */
    public void arm(int parties) {
        met = new AtomicBoolean();
        barrier = new CyclicBarrier(parties, () -> met.set(true));
    }

    /** Called from inside the fake Stripe by every racing request. */
    public void await() {
        try {
            barrier.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // Timeout or broken barrier: this round did not meet
        }
    }

    /** True if every request of the current round was inside the fake Stripe at the same moment. */
    public boolean met() {
        return met.get();
    }
}
