package org.theleakycauldron.diagonalley.orderservice.services;

import org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyCreateOrderResponseDTO;
import org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyGetOrderListResponseDTO;
import org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyGetOrderResponseDTO;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;

public interface DiagonAlleyOrderService {
    
    DiagonAlleyCreateOrderResponseDTO createOrder(Order order);
    void updateOrderStatus(String orderId, OrderStatus orderStatus);
    void deleteOrder(String uuid);
    DiagonAlleyGetOrderResponseDTO getOrder(String uuid);
    DiagonAlleyGetOrderListResponseDTO getOrders(String userId);

    /**
     * Marks the order as paid, but only if the payment provider says so. Calling it again for an
     * order that is already paid changes nothing and sends no second event.
     * @return the amount of the order
     * @throws org.theleakycauldron.diagonalley.orderservice.exceptions.PaymentNotCompletedException if it is not paid,
     *         or the order was cancelled (the provider is not asked then)
     */
    double confirmPayment(String orderId);

    /**
     * Ends an unpaid order after the buyer cancelled or the payment failed: closes the payment session, sets
     * CANCELLED and gives the stock back. Calling it for a cancelled order changes nothing.
     * If the provider says the order was paid, it becomes PAYMENT_COMPLETED and the stock stays taken.
     * @throws org.theleakycauldron.diagonalley.orderservice.exceptions.InvalidOrderStatusChangeException
     *         if the order is paid, or the provider says it was paid or will not close the session
     * @throws org.theleakycauldron.diagonalley.paymentservice.exceptions.PaymentStatusNotAvailableException
     *         if the provider cannot be reached (nothing changes)
     */
    void markPaymentFailed(String orderId);

    /**
     * One run of the timer for one order: if it is still open, asks the payment provider and completes it when
     * paid, or cancels it and gives the stock back when the session expired. Anything else leaves it alone.
     * An order that is not open any more is ignored. Throws if the provider cannot be reached.
     */
    void settleExpiredOrder(String orderId);
    
}
