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

    PaymentStatus closePaymentSession(String sessionId);

}
