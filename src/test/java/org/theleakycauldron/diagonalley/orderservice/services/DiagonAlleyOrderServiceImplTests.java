package org.theleakycauldron.diagonalley.orderservice.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.theleakycauldron.diagonalley.inventoryservice.services.DiagonAlleyStockService;
import org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyCreateOrderResponseDTO;
import org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyOrderLineDTO;
import org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyGetOrderListResponseDTO;
import org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyGetOrderResponseDTO;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderItem;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;
import org.theleakycauldron.diagonalley.orderservice.exceptions.CannotModifyDeletedOrderException;
import org.theleakycauldron.diagonalley.orderservice.exceptions.OrderNotFoundException;
import org.theleakycauldron.diagonalley.orderservice.exceptions.InvalidOrderStatusChangeException;
import org.theleakycauldron.diagonalley.orderservice.exceptions.PaymentNotCompletedException;
import org.theleakycauldron.diagonalley.orderservice.repositories.DiagonAlleyOrderRepository;
import org.theleakycauldron.diagonalley.paymentservice.enums.PaymentStatus;
import org.theleakycauldron.diagonalley.paymentservice.exceptions.PaymentStatusNotAvailableException;
import org.theleakycauldron.diagonalley.paymentservice.services.DiagonAlleyPaymentService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.EnumSource.Mode;
import org.junit.jupiter.params.provider.ValueSource;

@ExtendWith(MockitoExtension.class)
class DiagonAlleyOrderServiceImplTests {

    @Mock
    private DiagonAlleyOrderRepository orderRepository;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Mock
    private DiagonAlleyPaymentService paymentService;

    @Mock
    private DiagonAlleyStockService stockService;

    private PlatformTransactionManager transactionManager;

    private DiagonAlleyOrderServiceImpl service;

    @BeforeEach
    void setUp() {
        transactionManager = org.mockito.Mockito.mock(PlatformTransactionManager.class);
        org.mockito.Mockito.lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new DiagonAlleyOrderServiceImpl(orderRepository, kafkaTemplate, paymentService, stockService,
                new TransactionTemplate(transactionManager));
    }

    @Test
    void createOrder_savesOrderAndMapsUuid() {
        Order order = Order.builder()
                .uuid(UUID.fromString("66666666-6666-6666-6666-666666666666"))
                .build();

        when(orderRepository.save(order)).thenReturn(order);

        DiagonAlleyCreateOrderResponseDTO response = service.createOrder(order);

        assertEquals("66666666-6666-6666-6666-666666666666", response.getOrderId());
        verify(orderRepository).save(order);
    }

    @Test
    void updateOrderStatus_updatesOrderAndPublishesKafkaEvent() {
        Order order = Order.builder()
                .uuid(UUID.fromString("77777777-7777-7777-7777-777777777777"))
                .userId("user-1")
                .orderStatus(OrderStatus.CREATED)
                .isDeleted(false)
                .build();
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(orderRepository.save(order)).thenReturn(order);
        @SuppressWarnings({"rawtypes", "unchecked"})
        CompletableFuture<SendResult<String, String>> future = CompletableFuture.completedFuture((SendResult) null);
        when(kafkaTemplate.send(eq("order-status-changed"), any(String.class))).thenReturn(future);

        service.updateOrderStatus(order.getUuid().toString(), OrderStatus.PAYMENT_PENDING);

        assertEquals(OrderStatus.PAYMENT_PENDING, order.getOrderStatus());
        assertNotNull(order.getUpdatedAt());
        verify(orderRepository).save(order);

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq("order-status-changed"), payloadCaptor.capture());
        assertTrue(payloadCaptor.getValue().contains("PAYMENT_PENDING"));
        assertTrue(payloadCaptor.getValue().contains("user-1"));
    }

    @Test
    void updateOrderStatus_throwsWhenOrderMissing() {
        UUID orderId = UUID.fromString("88888888-8888-8888-8888-888888888888");
        when(orderRepository.findOrderByUuid(orderId)).thenReturn(Optional.empty());

        assertThrows(OrderNotFoundException.class, () -> service.updateOrderStatus(orderId.toString(), OrderStatus.PAYMENT_PENDING));
        verify(orderRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(String.class), any(String.class));
    }

    @Test
    void updateOrderStatus_throwsWhenOrderIsDeleted() {
        Order order = Order.builder()
                .uuid(UUID.fromString("99999999-9999-9999-9999-999999999999"))
                .isDeleted(true)
                .build();
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));

        assertThrows(CannotModifyDeletedOrderException.class, () -> service.updateOrderStatus(order.getUuid().toString(), OrderStatus.PAYMENT_PENDING));
        verify(orderRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(String.class), any(String.class));
    }

    @Test
    void deleteOrder_marksOrderAsDeleted() {
        Order order = Order.builder()
                .uuid(UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"))
                .isDeleted(false)
                .build();
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));

        service.deleteOrder(order.getUuid().toString());

        assertTrue(order.isDeleted());
        assertNotNull(order.getUpdatedAt());
    }

    @Test
    void deleteOrder_savesTheDeletedOrder() {
        Order order = Order.builder()
                .uuid(UUID.fromString("abababab-abab-abab-abab-abababababab"))
                .isDeleted(false)
                .build();
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));

        service.deleteOrder(order.getUuid().toString());

        ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(saved.capture());
        assertTrue(saved.getValue().isDeleted());
    }

    @Test
    void getOrder_mapsPersistedOrder() {
        Order order = Order.builder()
                .uuid(UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"))
                .orderStatus(OrderStatus.CREATED)
                .trackingNumber("track-1")
                .billAmount(50.0)
                .userId("user-1")
                .orderItems(List.of(OrderItem.builder().productId("product-1").quantity(1).unitPrice(50.0).totalPrice(50.0).build()))
                .build();
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));

        DiagonAlleyGetOrderResponseDTO response = service.getOrder(order.getUuid().toString());

        assertEquals("CREATED", response.getOrderStatus());
        assertEquals("track-1", response.getTrackingNumber());
        assertEquals(50.0, response.getBillAmount());
        assertEquals("user-1", response.getUserId());
    }

    @Test
    void getOrder_throwsWhenMissing() {
        UUID orderId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        when(orderRepository.findOrderByUuid(orderId)).thenReturn(Optional.empty());

        assertThrows(OrderNotFoundException.class, () -> service.getOrder(orderId.toString()));
    }

    @Test
    void getOrders_filtersDeletedOrders() {
        Order activeOrder = Order.builder()
                .uuid(UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd"))
                .orderStatus(OrderStatus.CREATED)
                .trackingNumber("track-active")
                .billAmount(25.0)
                .userId("user-1")
                .isDeleted(false)
                .orderItems(List.of(OrderItem.builder().productId("product-active").quantity(1).unitPrice(25.0).totalPrice(25.0).build()))
                .build();
        Order deletedOrder = Order.builder()
                .uuid(UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee"))
                .orderStatus(OrderStatus.CREATED)
                .trackingNumber("track-deleted")
                .billAmount(30.0)
                .userId("user-1")
                .isDeleted(true)
                .orderItems(List.of(OrderItem.builder().productId("product-deleted").quantity(1).unitPrice(30.0).totalPrice(30.0).build()))
                .build();
        when(orderRepository.findAllOrdersByUserId("user-1")).thenReturn(List.of(activeOrder, deletedOrder));

        DiagonAlleyGetOrderListResponseDTO response = service.getOrders("user-1");

        assertEquals(1, response.getOrders().size());
        assertEquals("track-active", response.getOrders().get(0).getTrackingNumber());
        assertNotNull(response.getOrders().get(0).getOrderItems());
    }

    @Test
    void getOrders_throwsWhenNoOrdersExist() {
        when(orderRepository.findAllOrdersByUserId("user-1")).thenReturn(List.of());

        assertThrows(OrderNotFoundException.class, () -> service.getOrders("user-1"));
    }

    // ---- payment callbacks ----

    private Order order(OrderStatus status, String sessionId) {
        return Order.builder()
                .uuid(UUID.randomUUID())
                .userId("user-1")
                .billAmount(250.0)
                .orderStatus(status)
                .stripeSessionId(sessionId)
                .isDeleted(false)
                .build();
    }

    private void stubKafka() {
        @SuppressWarnings({"rawtypes", "unchecked"})
        CompletableFuture<SendResult<String, String>> future = CompletableFuture.completedFuture((SendResult) null);
        when(kafkaTemplate.send(eq("order-status-changed"), any(String.class))).thenReturn(future);
    }

    @Test
    void confirmPayment_whenStripeSaysPaid_completesTheOrderAndSendsOneEvent() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.getPaymentStatus("cs_1")).thenReturn(PaymentStatus.SUCCESS);
        when(orderRepository.changeStatusIfOpen(eq(order.getUuid()), eq(OrderStatus.PAYMENT_COMPLETED), any())).thenReturn(1);
        stubKafka();

        double amount = service.confirmPayment(order.getUuid().toString());

        assertEquals(250.0, amount);
        assertEquals(OrderStatus.PAYMENT_COMPLETED, order.getOrderStatus());
        verify(orderRepository).changeStatusIfOpen(eq(order.getUuid()), eq(OrderStatus.PAYMENT_COMPLETED), any());
        verify(stockService, never()).returnStock(any(), anyInt());
        verify(kafkaTemplate).send(eq("order-status-changed"), any(String.class));
    }

    @Test
    void confirmPayment_whenAlreadyCompleted_answersAgainWithoutAskingStripeOrSendingAnEvent() {
        Order order = order(OrderStatus.PAYMENT_COMPLETED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));

        assertEquals(250.0, service.confirmPayment(order.getUuid().toString()));

        verify(paymentService, never()).getPaymentStatus(any());
        verify(orderRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(String.class), any(String.class));
    }

    @ParameterizedTest
    @EnumSource(value = PaymentStatus.class, mode = Mode.EXCLUDE, names = "SUCCESS")
    void confirmPayment_whenStripeDoesNotSayPaid_throwsAndLeavesTheOrderAlone(PaymentStatus paymentStatus) {
        Order order = order(OrderStatus.PAYMENT_PENDING, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.getPaymentStatus("cs_1")).thenReturn(paymentStatus);

        assertThrows(PaymentNotCompletedException.class, () -> service.confirmPayment(order.getUuid().toString()));

        assertEquals(OrderStatus.PAYMENT_PENDING, order.getOrderStatus());
        verify(orderRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(any(String.class), any(String.class));
    }

    @Test
    void confirmPayment_whenTheStatusLookupFails_leavesTheOrderAlone() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.getPaymentStatus("cs_1"))
                .thenThrow(new PaymentStatusNotAvailableException("stripe down", new RuntimeException()));

        assertThrows(PaymentStatusNotAvailableException.class, () -> service.confirmPayment(order.getUuid().toString()));

        assertEquals(OrderStatus.CREATED, order.getOrderStatus());
        verify(orderRepository, never()).save(any());
    }

    @Test
    void confirmPayment_whenOrderHasNoStripeSession_throwsWithoutAskingStripe() {
        Order order = order(OrderStatus.CREATED, null);
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));

        assertThrows(PaymentNotCompletedException.class, () -> service.confirmPayment(order.getUuid().toString()));

        verify(paymentService, never()).getPaymentStatus(any());
    }

    @Test
    void confirmPayment_throwsWhenOrderMissing() {
        UUID id = UUID.randomUUID();
        when(orderRepository.findOrderByUuid(id)).thenReturn(Optional.empty());

        assertThrows(OrderNotFoundException.class, () -> service.confirmPayment(id.toString()));
    }

    @Test
    void confirmPayment_throwsWhenOrderIsDeleted() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        order.setDeleted(true);
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));

        assertThrows(CannotModifyDeletedOrderException.class, () -> service.confirmPayment(order.getUuid().toString()));
    }

    @Test
    void confirmPayment_forACancelledOrder_throwsWithoutAskingStripe() {
        Order order = order(OrderStatus.CANCELLED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));

        assertThrows(PaymentNotCompletedException.class, () -> service.confirmPayment(order.getUuid().toString()));

        verify(paymentService, never()).getPaymentStatus(any());
        verify(orderRepository, never()).changeStatusIfOpen(any(), any(), any());
    }

    @Test
    void confirmPayment_whenAnotherCallerCompletedItFirst_answersAsPaidWithoutASecondEvent() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.getPaymentStatus("cs_1")).thenReturn(PaymentStatus.SUCCESS);
        when(orderRepository.changeStatusIfOpen(any(), any(), any())).thenReturn(0);
        when(orderRepository.findStatusByUuid(order.getUuid())).thenReturn(Optional.of(OrderStatus.PAYMENT_COMPLETED));

        assertEquals(250.0, service.confirmPayment(order.getUuid().toString()));

        verify(kafkaTemplate, never()).send(any(String.class), any(String.class));
    }

    @Test
    void confirmPayment_whenAnotherCallerCancelledItFirst_throws() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.getPaymentStatus("cs_1")).thenReturn(PaymentStatus.SUCCESS);
        when(orderRepository.changeStatusIfOpen(any(), any(), any())).thenReturn(0);
        when(orderRepository.findStatusByUuid(order.getUuid())).thenReturn(Optional.of(OrderStatus.CANCELLED));

        assertThrows(PaymentNotCompletedException.class, () -> service.confirmPayment(order.getUuid().toString()));
    }

    // ---- ending an unpaid order ----

    private static final String PRODUCT_A = "00000000-0000-4000-8000-00000000000a";
    private static final String PRODUCT_B = "ffffffff-0000-4000-8000-00000000000b";

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"CREATED", "PAYMENT_PENDING"})
    void markPaymentFailed_cancelsAnOpenOrderReturnsItsStockInProductOrderAndSendsOneEvent(OrderStatus before) {
        Order order = order(before, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.closePaymentSession("cs_1")).thenReturn(PaymentStatus.FAILED);
        when(orderRepository.changeStatusIfOpen(eq(order.getUuid()), eq(OrderStatus.CANCELLED), any())).thenReturn(1);
        // Stored in the wrong order on purpose
        when(orderRepository.findLinesByOrderUuid(order.getUuid())).thenReturn(List.of(
                new DiagonAlleyOrderLineDTO(PRODUCT_B, 2), new DiagonAlleyOrderLineDTO(PRODUCT_A, 5)));
        stubKafka();

        service.markPaymentFailed(order.getUuid().toString());

        assertEquals(OrderStatus.CANCELLED, order.getOrderStatus());
        InOrder inOrder = inOrder(stockService);
        inOrder.verify(stockService).returnStock(UUID.fromString(PRODUCT_A), 5);
        inOrder.verify(stockService).returnStock(UUID.fromString(PRODUCT_B), 2);
        verify(kafkaTemplate).send(eq("order-status-changed"), argThat((String message) -> message.contains("CANCELLED")));
        verify(transactionManager).commit(any());
    }

    @Test
    void markPaymentFailed_whenStockCannotBeReturned_rollsBackAndSendsNoEvent() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.closePaymentSession("cs_1")).thenReturn(PaymentStatus.FAILED);
        when(orderRepository.changeStatusIfOpen(any(), any(), any())).thenReturn(1);
        when(orderRepository.findLinesByOrderUuid(order.getUuid())).thenReturn(List.of(new DiagonAlleyOrderLineDTO(PRODUCT_A, 5)));
        doThrow(new IllegalStateException("database went away")).when(stockService).returnStock(any(), anyInt());

        assertThrows(IllegalStateException.class, () -> service.markPaymentFailed(order.getUuid().toString()));

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
        verify(kafkaTemplate, never()).send(any(String.class), any(String.class));
        assertEquals(OrderStatus.CREATED, order.getOrderStatus());
    }

    @Test
    void markPaymentFailed_forAnOpenOrderWithoutASession_cancelsItWithoutAskingStripe() {
        Order order = order(OrderStatus.CREATED, null);
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(orderRepository.changeStatusIfOpen(eq(order.getUuid()), eq(OrderStatus.CANCELLED), any())).thenReturn(1);
        stubKafka();

        service.markPaymentFailed(order.getUuid().toString());

        verify(paymentService, never()).closePaymentSession(any());
        assertEquals(OrderStatus.CANCELLED, order.getOrderStatus());
    }

    @Test
    void markPaymentFailed_forACancelledOrder_changesNothingAndDoesNotThrow() {
        Order order = order(OrderStatus.CANCELLED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));

        service.markPaymentFailed(order.getUuid().toString());

        verify(paymentService, never()).closePaymentSession(any());
        verify(orderRepository, never()).changeStatusIfOpen(any(), any(), any());
        verify(kafkaTemplate, never()).send(any(String.class), any(String.class));
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, mode = Mode.EXCLUDE, names = {"CREATED", "PAYMENT_PENDING", "CANCELLED"})
    void markPaymentFailed_refusesAPaidOrAnyOtherStatusAndChangesNothing(OrderStatus before) {
        Order order = order(before, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));

        assertThrows(InvalidOrderStatusChangeException.class, () -> service.markPaymentFailed(order.getUuid().toString()));

        assertEquals(before, order.getOrderStatus());
        verify(paymentService, never()).closePaymentSession(any());
        verify(orderRepository, never()).changeStatusIfOpen(any(), any(), any());
        verify(kafkaTemplate, never()).send(any(String.class), any(String.class));
    }

    @Test
    void markPaymentFailed_whenStripeSaysPaid_completesTheOrderKeepsTheStockAndThrows() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.closePaymentSession("cs_1")).thenReturn(PaymentStatus.SUCCESS);
        when(orderRepository.changeStatusIfOpen(eq(order.getUuid()), eq(OrderStatus.PAYMENT_COMPLETED), any())).thenReturn(1);
        stubKafka();

        assertThrows(InvalidOrderStatusChangeException.class, () -> service.markPaymentFailed(order.getUuid().toString()));

        assertEquals(OrderStatus.PAYMENT_COMPLETED, order.getOrderStatus());
        verify(stockService, never()).returnStock(any(), anyInt());
        verify(kafkaTemplate).send(eq("order-status-changed"), argThat((String message) -> message.contains("PAYMENT_COMPLETED")));
    }

    @Test
    void markPaymentFailed_whenStripeWillNotCloseTheSession_throwsAndChangesNothing() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.closePaymentSession("cs_1")).thenReturn(PaymentStatus.PENDING);

        assertThrows(InvalidOrderStatusChangeException.class, () -> service.markPaymentFailed(order.getUuid().toString()));

        assertEquals(OrderStatus.CREATED, order.getOrderStatus());
        verify(orderRepository, never()).changeStatusIfOpen(any(), any(), any());
        verify(kafkaTemplate, never()).send(any(String.class), any(String.class));
    }

    @Test
    void markPaymentFailed_whenStripeCannotBeReached_throwsAndChangesNothing() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.closePaymentSession("cs_1"))
                .thenThrow(new PaymentStatusNotAvailableException("stripe down", new RuntimeException()));

        assertThrows(PaymentStatusNotAvailableException.class, () -> service.markPaymentFailed(order.getUuid().toString()));

        verify(orderRepository, never()).changeStatusIfOpen(any(), any(), any());
        verify(stockService, never()).returnStock(any(), anyInt());
    }

    @Test
    void markPaymentFailed_whenAnotherCallerCancelledItFirst_answersAsCancelledWithoutStockOrEvent() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.closePaymentSession("cs_1")).thenReturn(PaymentStatus.FAILED);
        when(orderRepository.changeStatusIfOpen(any(), any(), any())).thenReturn(0);
        when(orderRepository.findStatusByUuid(order.getUuid())).thenReturn(Optional.of(OrderStatus.CANCELLED));

        service.markPaymentFailed(order.getUuid().toString());

        verify(stockService, never()).returnStock(any(), anyInt());
        verify(kafkaTemplate, never()).send(any(String.class), any(String.class));
    }

    @Test
    void markPaymentFailed_whenAnotherCallerCompletedItFirst_throws() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.closePaymentSession("cs_1")).thenReturn(PaymentStatus.FAILED);
        when(orderRepository.changeStatusIfOpen(any(), any(), any())).thenReturn(0);
        when(orderRepository.findStatusByUuid(order.getUuid())).thenReturn(Optional.of(OrderStatus.PAYMENT_COMPLETED));

        assertThrows(InvalidOrderStatusChangeException.class, () -> service.markPaymentFailed(order.getUuid().toString()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"send throws", "future fails"})
    void markPaymentFailed_whenTheEventCannotBeSent_keepsTheChangeAndDoesNotThrow(String how) {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.closePaymentSession("cs_1")).thenReturn(PaymentStatus.FAILED);
        when(orderRepository.changeStatusIfOpen(any(), any(), any())).thenReturn(1);
        if (how.equals("send throws")) {
            when(kafkaTemplate.send(eq("order-status-changed"), any(String.class))).thenThrow(new IllegalStateException("broker down"));
        } else {
            when(kafkaTemplate.send(eq("order-status-changed"), any(String.class)))
                    .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));
        }

        service.markPaymentFailed(order.getUuid().toString());

        assertEquals(OrderStatus.CANCELLED, order.getOrderStatus());
        verify(transactionManager).commit(any());
    }

    // ---- the timer, one order ----

    @Test
    void settleExpiredOrder_cancelsAnOrderWhoseSessionExpired() {
        Order order = order(OrderStatus.PAYMENT_PENDING, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.getPaymentStatus("cs_1")).thenReturn(PaymentStatus.FAILED);
        when(orderRepository.changeStatusIfOpen(eq(order.getUuid()), eq(OrderStatus.CANCELLED), any())).thenReturn(1);
        stubKafka();

        service.settleExpiredOrder(order.getUuid().toString());

        assertEquals(OrderStatus.CANCELLED, order.getOrderStatus());
        verify(orderRepository).findLinesByOrderUuid(order.getUuid());
    }

    @Test
    void settleExpiredOrder_completesAPaidOrder() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.getPaymentStatus("cs_1")).thenReturn(PaymentStatus.SUCCESS);
        when(orderRepository.changeStatusIfOpen(eq(order.getUuid()), eq(OrderStatus.PAYMENT_COMPLETED), any())).thenReturn(1);
        stubKafka();

        service.settleExpiredOrder(order.getUuid().toString());

        assertEquals(OrderStatus.PAYMENT_COMPLETED, order.getOrderStatus());
        verify(stockService, never()).returnStock(any(), anyInt());
    }

    @Test
    void settleExpiredOrder_leavesAnOrderAloneWhileStripeStillHasItOpen() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.getPaymentStatus("cs_1")).thenReturn(PaymentStatus.PENDING);

        service.settleExpiredOrder(order.getUuid().toString());

        verify(orderRepository, never()).changeStatusIfOpen(any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, mode = Mode.EXCLUDE, names = {"CREATED", "PAYMENT_PENDING"})
    void settleExpiredOrder_ignoresAnOrderThatIsNotOpen(OrderStatus status) {
        Order order = order(status, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));

        service.settleExpiredOrder(order.getUuid().toString());

        verify(paymentService, never()).getPaymentStatus(any());
        verify(orderRepository, never()).changeStatusIfOpen(any(), any(), any());
    }

    @Test
    void settleExpiredOrder_cancelsAnOpenOrderWithoutASessionWithoutAskingStripe() {
        Order order = order(OrderStatus.CREATED, null);
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(orderRepository.changeStatusIfOpen(eq(order.getUuid()), eq(OrderStatus.CANCELLED), any())).thenReturn(1);
        stubKafka();

        service.settleExpiredOrder(order.getUuid().toString());

        verify(paymentService, never()).getPaymentStatus(any());
        assertEquals(OrderStatus.CANCELLED, order.getOrderStatus());
    }

    @Test
    void settleExpiredOrder_whenStripeCannotBeReached_throws() {
        Order order = order(OrderStatus.CREATED, "cs_1");
        when(orderRepository.findOrderByUuid(order.getUuid())).thenReturn(Optional.of(order));
        when(paymentService.getPaymentStatus("cs_1"))
                .thenThrow(new PaymentStatusNotAvailableException("stripe down", new RuntimeException()));

        assertThrows(PaymentStatusNotAvailableException.class, () -> service.settleExpiredOrder(order.getUuid().toString()));

        verify(orderRepository, never()).changeStatusIfOpen(any(), any(), any());
    }
}
