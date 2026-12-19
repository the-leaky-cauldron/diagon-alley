package org.theleakycauldron.diagonalley.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.paymentservice.dtos.DiagonAlleyPaymentSessionDTO;
import org.theleakycauldron.diagonalley.paymentservice.enums.PaymentStatus;
import org.theleakycauldron.diagonalley.paymentservice.services.DiagonAlleyPaymentService;

/**
 * Installs a fake Stripe on the mocked payment service. It remembers every session it created and every
 * session that was closed, lets a test run code while a session is being created, and can make
 * the racing requests meet inside Stripe.
 */
public final class StripeFake {

    public final Queue<String> created = new ConcurrentLinkedQueue<>();
    public final Queue<String> closed = new ConcurrentLinkedQueue<>();
    public final Rendezvous rendezvous = new Rendezvous();
    private volatile Runnable duringCreate = () -> { };
    private volatile boolean meetWhenCreating;

    public static StripeFake install(DiagonAlleyPaymentService paymentService) {
        StripeFake fake = new StripeFake();
        when(paymentService.createPaymentSession(any(Order.class))).thenAnswer(invocation -> {
            if (fake.meetWhenCreating) {
                fake.rendezvous.await();
            }
            fake.duringCreate.run();
            String id = "cs_test_" + UUID.randomUUID();
            fake.created.add(id);
            return DiagonAlleyPaymentSessionDTO.builder().sessionId(id).paymentLink("https://pay.test/" + id).build();
        });
        when(paymentService.closePaymentSession(anyString())).thenAnswer(invocation -> {
            fake.closed.add(invocation.getArgument(0));
            return PaymentStatus.FAILED;
        });
        return fake;
    }

    /** Runs while a session is being created, with no transaction of the checkout around it. */
    public StripeFake duringCreate(Runnable action) {
        this.duringCreate = action;
        return this;
    }

    /** Makes every call to create a session wait for the other racing requests. */
    public StripeFake meetWhenCreating() {
        this.meetWhenCreating = true;
        return this;
    }

    /** Sessions that were created, never closed, and belong to no order: the buyer could never pay or cancel them. */
    public Set<String> leaked(Set<String> sessionsOfOrders) {
        Set<String> leaked = new HashSet<>(created);
        leaked.removeAll(closed);
        leaked.removeAll(sessionsOfOrders);
        return leaked;
    }
}
