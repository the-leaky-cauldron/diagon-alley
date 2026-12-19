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
     * @throws org.theleakycauldron.diagonalley.orderservice.exceptions.PaymentNotCompletedException if it is not paid
     */
    double confirmPayment(String orderId);

    /**
     * Records a failed payment. Only an order in CREATED or PAYMENT_PENDING may change.
     * @throws org.theleakycauldron.diagonalley.orderservice.exceptions.InvalidOrderStatusChangeException otherwise
     */
    void markPaymentFailed(String orderId);
    
}
