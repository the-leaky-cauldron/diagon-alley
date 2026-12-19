package org.theleakycauldron.diagonalley.orderservice.services;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;
import org.theleakycauldron.diagonalley.dtos.DiagonAlleyOrderStatusKafkaRequestDTO;
import org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyCreateOrderResponseDTO;
import org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyGetOrderListResponseDTO;
import org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyGetOrderResponseDTO;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;
import org.theleakycauldron.diagonalley.orderservice.exceptions.CannotModifyDeletedOrderException;
import org.theleakycauldron.diagonalley.orderservice.exceptions.InvalidOrderStatusChangeException;
import org.theleakycauldron.diagonalley.orderservice.exceptions.OrderNotFoundException;
import org.theleakycauldron.diagonalley.orderservice.exceptions.PaymentNotCompletedException;
import org.theleakycauldron.diagonalley.orderservice.repositories.DiagonAlleyOrderRepository;
import org.theleakycauldron.diagonalley.orderservice.utils.DiagonAlleyOrderUtils;
import org.theleakycauldron.diagonalley.paymentservice.enums.PaymentStatus;
import org.theleakycauldron.diagonalley.paymentservice.services.DiagonAlleyPaymentService;

@Service
public class DiagonAlleyOrderServiceImpl implements DiagonAlleyOrderService{

    private final DiagonAlleyOrderRepository orderRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final DiagonAlleyPaymentService paymentService;

    public DiagonAlleyOrderServiceImpl(
        DiagonAlleyOrderRepository orderRepository,
        KafkaTemplate<String, String> kafkaTemplate,
        DiagonAlleyPaymentService paymentService
    ) {
        this.orderRepository = orderRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.paymentService = paymentService;
    }

    @Override
    public DiagonAlleyCreateOrderResponseDTO createOrder(Order order) {

        Order savedOrder = orderRepository.save(order);

        return DiagonAlleyOrderUtils.convertOrderToOrderResponseDTO(savedOrder);

    }

    @Override
    public void updateOrderStatus(String orderId, OrderStatus orderStatus) {
        
        LocalDateTime now = LocalDateTime.now();

        Optional<Order> persistedOrderOptional = orderRepository.findOrderByUuid(UUID.fromString(orderId));

        if(persistedOrderOptional.isEmpty()) {
            throw new OrderNotFoundException("Order not found");
        }

        Order persistedOrder = persistedOrderOptional.get();
        
        if(persistedOrder.isDeleted()) {
            throw new CannotModifyDeletedOrderException("Cannot modify deleted order");
        }

        persistedOrder.setUpdatedAt(now);
        persistedOrder.setOrderStatus(orderStatus);


        orderRepository.save(persistedOrder);

        DiagonAlleyOrderStatusKafkaRequestDTO requestDTO = DiagonAlleyOrderStatusKafkaRequestDTO.builder()
                                                                    .orderStatus(orderStatus.name())
                                                                    .userId(persistedOrder.getUserId())
                                                                    .build();
        try {

            CompletableFuture<SendResult<String, String>> kafkaMessage = null;
            kafkaMessage = kafkaTemplate.send("order-status-changed", requestDTO.toString());

            kafkaMessage.whenComplete((result, ex) -> {
                if(ex != null ) throw new RuntimeException(ex.getMessage());
            });
        }catch(Exception ex) {
            throw new RuntimeException(ex.getMessage());
        }


    }

    @Override
    public void deleteOrder(String uuid) {
        Optional<Order> persistedOrder = orderRepository.findOrderByUuid(UUID.fromString(uuid));

        LocalDateTime now = LocalDateTime.now();

        if(persistedOrder.isEmpty()) {
            throw new OrderNotFoundException("Order not found");
        }

        Order order = persistedOrder.get();
        order.setUpdatedAt(now);
        order.setDeleted(true);
        orderRepository.save(order);
    }

    @Override
    public DiagonAlleyGetOrderResponseDTO getOrder(String uuid) {
        
        Optional<Order> persistedOrder = orderRepository.findOrderByUuid(UUID.fromString(uuid));

        if(persistedOrder.isEmpty()) {
            throw new OrderNotFoundException("Order not found");
        }

        Order order = persistedOrder.get();

        return DiagonAlleyOrderUtils.convertOrderToGetOrderResponseDTO(order);

    }

    @Override
    public DiagonAlleyGetOrderListResponseDTO getOrders(String userId) {
    
        List<Order> orders = orderRepository.findAllOrdersByUserId(userId);
        if(orders.isEmpty()) {
            throw new OrderNotFoundException("Order not found");
        }

        orders = orders.stream().filter(order -> !order.isDeleted()).toList();

        return DiagonAlleyOrderUtils.convertOrderListToGetOrderListResponseDTO(orders);

    }

    @Override
    public double confirmPayment(String orderId) {

        Order order = findModifiableOrder(orderId);

        if(order.getOrderStatus() == OrderStatus.PAYMENT_COMPLETED) {
            return order.getBillAmount();
        }

        // The caller's word is not enough: ask the payment provider
        if(order.getStripeSessionId() == null
                || paymentService.getPaymentStatus(order.getStripeSessionId()) != PaymentStatus.SUCCESS) {
            throw new PaymentNotCompletedException("Payment for this order has not been completed");
        }

        updateOrderStatus(orderId, OrderStatus.PAYMENT_COMPLETED);

        return order.getBillAmount();
    }

    @Override
    public void markPaymentFailed(String orderId) {

        Order order = findModifiableOrder(orderId);

        if(order.getOrderStatus() != OrderStatus.CREATED && order.getOrderStatus() != OrderStatus.PAYMENT_PENDING) {
            throw new InvalidOrderStatusChangeException("Order is " + order.getOrderStatus() + " and can no longer be marked as unpaid");
        }

        updateOrderStatus(orderId, OrderStatus.PAYMENT_PENDING);
    }

    private Order findModifiableOrder(String orderId) {

        Order order = orderRepository.findOrderByUuid(UUID.fromString(orderId))
                .orElseThrow(() -> new OrderNotFoundException("Order not found"));

        if(order.isDeleted()) {
            throw new CannotModifyDeletedOrderException("Cannot modify deleted order");
        }

        return order;
    }

}
