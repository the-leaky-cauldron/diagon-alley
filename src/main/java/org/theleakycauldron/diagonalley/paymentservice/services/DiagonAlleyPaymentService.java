package org.theleakycauldron.diagonalley.paymentservice.services;

import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.paymentservice.dtos.DiagonAlleyPaymentSessionDTO;
import org.theleakycauldron.diagonalley.paymentservice.enums.PaymentStatus;

public interface DiagonAlleyPaymentService {

    DiagonAlleyPaymentSessionDTO createPaymentSession(Order order);

    /**
     * Asks the payment provider, never the caller, whether the session was paid.
     * Throws if the provider cannot be reached: an unknown state must not count as paid.
     */
    PaymentStatus getPaymentStatus(String sessionId);

    /**
     * Closes the session so that it can no longer be paid, unless it was paid before.
     * @return FAILED when the session is now closed or was already expired, SUCCESS when it had been paid,
     *         PENDING when Stripe will not close it and it is not paid
     * @throws org.theleakycauldron.diagonalley.paymentservice.exceptions.PaymentStatusNotAvailableException
     *         if the provider cannot be reached
     */
    PaymentStatus closePaymentSession(String sessionId);

}
