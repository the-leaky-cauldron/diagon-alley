package org.theleakycauldron.diagonalley.orderservice.services;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.theleakycauldron.diagonalley.dtos.DiagonAlleyOrderStatusKafkaRequestDTO;
import org.theleakycauldron.diagonalley.inventoryservice.services.DiagonAlleyStockService;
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

@Slf4j
@Service
public class DiagonAlleyOrderServiceImpl implements DiagonAlleyOrderService{

    private final DiagonAlleyOrderRepository orderRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final DiagonAlleyPaymentService paymentService;
    private final DiagonAlleyStockService stockService;
    private final TransactionTemplate transactionTemplate;

    public DiagonAlleyOrderServiceImpl(
        DiagonAlleyOrderRepository orderRepository,
        KafkaTemplate<String, String> kafkaTemplate,
        DiagonAlleyPaymentService paymentService,
        DiagonAlleyStockService stockService,
        TransactionTemplate transactionTemplate
    ) {
        this.orderRepository = orderRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.paymentService = paymentService;
        this.stockService = stockService;
        this.transactionTemplate = transactionTemplate;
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

        if(isPaid(order.getOrderStatus())) {
            return order.getBillAmount();
        }

        // A cancelled order has had its stock returned: it cannot be paid any more, and Stripe need not be asked
        if(!isOpen(order.getOrderStatus())) {
            throw new PaymentNotCompletedException("Order is " + order.getOrderStatus() + " and cannot be paid");
        }

        // The caller's word is not enough: ask the payment provider
        if(order.getStripeSessionId() == null
                || paymentService.getPaymentStatus(order.getStripeSessionId()) != PaymentStatus.SUCCESS) {
            throw new PaymentNotCompletedException("Payment for this order has not been completed");
        }

        if(!changeIfOpen(order, OrderStatus.PAYMENT_COMPLETED)) {
            // Someone else ended the order first: answer for the status it has now
            OrderStatus now = currentStatusOf(order);
            if(!isPaid(now)) {
                throw new PaymentNotCompletedException("Order is " + now + " and cannot be paid");
            }
        }

        return order.getBillAmount();
    }

    @Override
    public void markPaymentFailed(String orderId) {

        Order order = findModifiableOrder(orderId);
        OrderStatus status = order.getOrderStatus();

        if(status == OrderStatus.CANCELLED) {
            return;
        }
        if(!isOpen(status)) {
            throw new InvalidOrderStatusChangeException("Order is " + status + " and can no longer be cancelled");
        }

        if(order.getStripeSessionId() == null) {
            cancel(order);
            return;
        }

        // No transaction is open here: Stripe can be slow
        PaymentStatus sessionStatus = paymentService.closePaymentSession(order.getStripeSessionId());

        if(sessionStatus == PaymentStatus.SUCCESS) {
            // Paid after all: the stock stays taken
            changeIfOpen(order, OrderStatus.PAYMENT_COMPLETED);
            throw new InvalidOrderStatusChangeException("Order has been paid and cannot be cancelled");
        }
        if(sessionStatus == PaymentStatus.PENDING) {
            throw new InvalidOrderStatusChangeException("The payment session could not be closed yet; the order is settled later");
        }

        cancel(order);
    }

    @Override
    public void settleExpiredOrder(String orderId) {

        Order order = orderRepository.findOrderByUuid(UUID.fromString(orderId)).orElse(null);
        if(order == null || !isOpen(order.getOrderStatus())) {
            return;
        }

        if(order.getStripeSessionId() == null) {
            changeIfOpen(order, OrderStatus.CANCELLED);
            return;
        }

        PaymentStatus sessionStatus = paymentService.getPaymentStatus(order.getStripeSessionId());
        if(sessionStatus == PaymentStatus.SUCCESS) {
            changeIfOpen(order, OrderStatus.PAYMENT_COMPLETED);
        } else if(sessionStatus == PaymentStatus.FAILED) {
            changeIfOpen(order, OrderStatus.CANCELLED);
        }
    }

    // Cancels an open order. If another caller was faster, answers for the status the order has now.
    private void cancel(Order order) {
        if(changeIfOpen(order, OrderStatus.CANCELLED)) {
            return;
        }
        OrderStatus now = currentStatusOf(order);
        if(now != OrderStatus.CANCELLED) {
            throw new InvalidOrderStatusChangeException("Order is " + now + " and can no longer be cancelled");
        }
    }

    /**
     * The one place where an open order ends. A single conditional UPDATE decides who wins; only the winner
     * gives the stock back, in the same transaction, and sends the event once that transaction has committed.
     */
    private boolean changeIfOpen(Order order, OrderStatus newStatus) {

        UUID uuid = order.getUuid();
        LocalDateTime now = LocalDateTime.now();

        boolean won = Boolean.TRUE.equals(transactionTemplate.execute(status -> {
            if(orderRepository.changeStatusIfOpen(uuid, newStatus, now) == 0) {
                return false;
            }
            if(newStatus == OrderStatus.CANCELLED) {
                returnStock(uuid);
            }
            return true;
        }));

        if(won) {
            // The bulk update does not refresh the order that is already loaded
            order.setOrderStatus(newStatus);
            order.setUpdatedAt(now);
            sendStatusEvent(order, newStatus);
        }
        return won;
    }

    // Read from the database, as the bulk update leaves loaded orders as they were. Lines are handled in
    // product-id order (as text, so 'ffff...' comes after '0000...'), like taking stock, so that two transactions
    // cannot wait for each other.
    private void returnStock(UUID orderUuid) {
        orderRepository.findLinesByOrderUuid(orderUuid).stream()
                .sorted(Comparator.comparing(line -> UUID.fromString(line.productId()).toString()))
                .forEach(line -> stockService.returnStock(UUID.fromString(line.productId()), line.quantity()));
    }

    private OrderStatus currentStatusOf(Order order) {
        return orderRepository.findStatusByUuid(order.getUuid()).orElseThrow(() -> new OrderNotFoundException("Order not found"));
    }

    // The change is stored already, so a broken Kafka must not turn it into an error for the buyer
    private void sendStatusEvent(Order order, OrderStatus orderStatus) {
        try {
            DiagonAlleyOrderStatusKafkaRequestDTO requestDTO = DiagonAlleyOrderStatusKafkaRequestDTO.builder()
                    .orderStatus(orderStatus.name())
                    .userId(order.getUserId())
                    .build();
            kafkaTemplate.send("order-status-changed", requestDTO.toString()).whenComplete((result, ex) -> {
                if(ex != null) {
                    log.error("Could not send the {} event of order {}", orderStatus, order.getUuid(), ex);
                }
            });
        } catch(Exception ex) {
            log.error("Could not send the {} event of order {}", orderStatus, order.getUuid(), ex);
        }
    }

    private static boolean isOpen(OrderStatus status) {
        return status == OrderStatus.CREATED || status == OrderStatus.PAYMENT_PENDING;
    }

    private static boolean isPaid(OrderStatus status) {
        return status == OrderStatus.PAYMENT_COMPLETED || status == OrderStatus.PROCESSING
                || status == OrderStatus.SHIPPED || status == OrderStatus.DELIVERED;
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
